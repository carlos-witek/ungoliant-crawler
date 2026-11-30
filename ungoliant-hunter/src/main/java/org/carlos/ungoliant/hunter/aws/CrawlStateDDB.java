package org.carlos.ungoliant.hunter.aws;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.carlos.ungoliant.hunter.HunterApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/**
 * The crawl state shared by all ungoliant-hunter instances, kept in one
 * DynamoDB table: the claimed URLs and how many pages they add up to, the seed
 * hosts, and when the next request to each host may start. Every change is a
 * conditional write, so instances never overwrite each other. The state is
 * never expired: it lasts as long as the table.
 *
 * <p>
 * Every method throws {@link UnavailableException} if DynamoDB cannot do the
 * work, and the SDK's {@link AbortedException} if the thread is interrupted.
 */
@Component
@Profile("!" + HunterApplication.SEED_PROFILE)
public class CrawlStateDDB {

    /** The outcome of trying to claim a URL. */
    public enum Claim {
        CLAIMED,
        ALREADY_SEEN,
        PAGE_LIMIT_REACHED
    }

    static final int MAX_ATTEMPTS = 10;

    private static final String KEY = "pk";
    private static final String PAGES_KEY = "pages";
    private static final String CLAIMED_BY = "claimedBy";
    private static final String NEXT_START = "nextStart";
    private static final String CONDITION_FAILED = "ConditionalCheckFailed";

    private final DynamoDbClient dynamoDb;
    private final String table;
    private final Clock clock;

    public CrawlStateDDB(
        final DynamoDbClient dynamoDb,
        @Value("${hunter.crawl-state.table}") final String table,
        final Clock clock
    ) {
        this.dynamoDb = dynamoDb;
        this.table = table;
        this.clock = clock;
    }

    /**
     * Claims {@code url} for {@code claimant} and counts it as one page, both in
     * one transaction, unless the URL is taken or {@code maxPages} pages are
     * claimed already. The same claimant may claim its URL again without it being
     * counted twice: that is a message delivered again after the instance working
     * on it stopped.
     */
    public Claim claim(final URI url, final String claimant, final int maxPages) {
        return call(() -> {
            final String key = "url#" + sha256(url.toString());
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                final Map<String, AttributeValue> item = read(key);
                if (!item.isEmpty()) {
                    return claimant.equals(item.get(CLAIMED_BY).s()) ? Claim.CLAIMED : Claim.ALREADY_SEEN;
                }
                if (maxPages < 1) {
                    return Claim.PAGE_LIMIT_REACHED;
                }
                try {
                    dynamoDb
                        .transactWriteItems(r -> r.transactItems(newClaim(key, url, claimant), countOnePage(maxPages)));
                    return Claim.CLAIMED;
                } catch (final TransactionCanceledException e) {
                    // One reason per item, in order: the claim, then the page counter.
                    final List<CancellationReason> reasons = e.cancellationReasons();
                    if (CONDITION_FAILED.equals(reasons.get(0).code())) {
                        continue; // claimed by someone else just now: read it again
                    }
                    if (CONDITION_FAILED.equals(reasons.get(1).code())) {
                        return Claim.PAGE_LIMIT_REACHED;
                    }
                    backOff(attempt); // collided with another transaction on the counter
                }
            }
            throw new UnavailableException("could not claim " + url + " in " + MAX_ATTEMPTS + " attempts");
        });
    }

    /** Records {@code host} as one a seed URL is on. */
    public void addSeedHost(final String host) {
        call(() -> dynamoDb.putItem(r -> r.tableName(table).item(Map.of(KEY, text("seed#" + host)))));
    }

    public boolean isSeedHost(final String host) {
        return call(() -> !read("seed#" + host).isEmpty());
    }

    /**
     * Reserves the next time a request to {@code host} may start, keeping starts at
     * least {@code interval} apart across all instances. Their clocks are assumed
     * to agree.
     *
     * @return how long the caller has to wait before starting its request
     */
    public Duration reserveStart(final String host, final Duration interval) {
        return call(() -> {
            final String key = "host#" + host;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                final long now = clock.millis();
                // Others are waiting for this host: take the slot after the last one.
                final Optional<Map<String, AttributeValue>> queued = update(
                    key,
                    "SET nextStart = nextStart + :interval",
                    "nextStart > :now",
                    Map.of(":interval", number(interval.toMillis()), ":now", number(now))
                );
                if (queued.isPresent()) {
                    return Duration.ofMillis(Long.parseLong(queued.get().get(NEXT_START).n()) - now);
                }
                // The host is free: start now.
                final Optional<Map<String, AttributeValue>> free = update(
                    key,
                    "SET nextStart = :next",
                    "attribute_not_exists(nextStart) OR nextStart <= :now",
                    Map.of(":next", number(now + interval.toMillis()), ":now", number(now))
                );
                if (free.isPresent()) {
                    return Duration.ZERO;
                }
                backOff(attempt); // another instance got in between the two writes
            }
            throw new UnavailableException("could not reserve a start for " + host);
        });
    }

    private Map<String, AttributeValue> read(final String key) {
        return dynamoDb.getItem(r -> r.tableName(table).key(Map.of(KEY, text(key))).consistentRead(true)).item();
    }

    private TransactWriteItem newClaim(final String key, final URI url, final String claimant) {
        return TransactWriteItem
            .builder()
            .put(
                p -> p
                    .tableName(table)
                    .item(Map.of(KEY, text(key), "url", text(url.toString()), CLAIMED_BY, text(claimant)))
                    .conditionExpression("attribute_not_exists(pk)")
            )
            .build();
    }

    private TransactWriteItem countOnePage(final int maxPages) {
        return TransactWriteItem
            .builder()
            .update(
                u -> u
                    .tableName(table)
                    .key(Map.of(KEY, text(PAGES_KEY)))
                    .updateExpression("ADD pageCount :one")
                    .conditionExpression("attribute_not_exists(pageCount) OR pageCount < :max")
                    .expressionAttributeValues(Map.of(":one", number(1), ":max", number(maxPages)))
            )
            .build();
    }

    /** The item's previous values, or empty if the condition did not hold. */
    private Optional<Map<String, AttributeValue>> update(
        final String key,
        final String expression,
        final String condition,
        final Map<String, AttributeValue> values
    ) {
        try {
            return Optional
                .of(
                    dynamoDb
                        .updateItem(
                            r -> r
                                .tableName(table)
                                .key(Map.of(KEY, text(key)))
                                .updateExpression(expression)
                                .conditionExpression(condition)
                                .expressionAttributeValues(values)
                                .returnValues(ReturnValue.UPDATED_OLD)
                        )
                        .attributes()
                );
        } catch (final ConditionalCheckFailedException e) {
            return Optional.empty();
        }
    }

    private static <T> T call(final Supplier<T> work) {
        try {
            return work.get();
        } catch (final AbortedException e) {
            throw e;
        } catch (final SdkException e) {
            throw new UnavailableException(e.getMessage(), e);
        }
    }

    private static void backOff(final int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(1, 10L * attempt + 1));
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw AbortedException.builder().message("Interrupted").cause(e).build();
        }
    }

    private static AttributeValue text(final String value) {
        return AttributeValue.fromS(value);
    }

    private static AttributeValue number(final long value) {
        return AttributeValue.fromN(Long.toString(value));
    }

    private static String sha256(final String text) {
        try {
            final byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    /** DynamoDB could not be reached, or could not complete a change. */
    public static class UnavailableException extends RuntimeException {

        public UnavailableException(final String message) {
            super(message);
        }

        public UnavailableException(final String message, final Throwable cause) {
            super(message, cause);
        }
    }
}
