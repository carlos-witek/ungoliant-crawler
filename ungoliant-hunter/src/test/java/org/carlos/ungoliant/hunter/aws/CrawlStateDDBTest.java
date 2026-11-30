package org.carlos.ungoliant.hunter.aws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.AbortedException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsResponse;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse;

@SuppressWarnings("unchecked")
class CrawlStateDDBTest {

    private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");
    private static final URI URL = URI.create("https://example.com/");

    private final DynamoDbClient dynamoDb = mock(DynamoDbClient.class);
    private final CrawlStateDDB state = new CrawlStateDDB(dynamoDb, "crawl-state", Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void claimsANewUrlAndCountsItInOneTransaction() {
        reads(unclaimed());
        when(dynamoDb.transactWriteItems(any(Consumer.class))).thenReturn(TransactWriteItemsResponse.builder().build());

        assertThat(state.claim(URL, "m1", 100)).isEqualTo(CrawlStateDDB.Claim.CLAIMED);

        final ArgumentCaptor<Consumer<TransactWriteItemsRequest.Builder>> captor = ArgumentCaptor
            .forClass(Consumer.class);
        verify(dynamoDb).transactWriteItems(captor.capture());
        final TransactWriteItemsRequest.Builder builder = TransactWriteItemsRequest.builder();
        captor.getValue().accept(builder);
        final var items = builder.build().transactItems();
        assertThat(items).hasSize(2);
        assertThat(items.get(0).put().tableName()).isEqualTo("crawl-state");
        assertThat(items.get(0).put().item().get("claimedBy").s()).isEqualTo("m1");
        assertThat(items.get(0).put().conditionExpression()).isEqualTo("attribute_not_exists(pk)");
        assertThat(items.get(1).update().conditionExpression())
            .isEqualTo("attribute_not_exists(pageCount) OR pageCount < :max");
        assertThat(items.get(1).update().expressionAttributeValues().get(":max").n()).isEqualTo("100");
    }

    @Test
    void theSameClaimantMayClaimAgainWithoutBeingCountedTwice() {
        reads(claimedBy("m1"));

        assertThat(state.claim(URL, "m1", 100)).isEqualTo(CrawlStateDDB.Claim.CLAIMED);

        verify(dynamoDb, never()).transactWriteItems(any(Consumer.class));
    }

    @Test
    void aUrlClaimedByAnotherMessageIsAlreadySeen() {
        reads(claimedBy("m1"));

        assertThat(state.claim(URL, "m2", 100)).isEqualTo(CrawlStateDDB.Claim.ALREADY_SEEN);
    }

    @Test
    void reportsThePageLimitWhenTheCounterRefuses() {
        reads(unclaimed());
        when(dynamoDb.transactWriteItems(any(Consumer.class))).thenThrow(cancelled("None", "ConditionalCheckFailed"));

        assertThat(state.claim(URL, "m1", 100)).isEqualTo(CrawlStateDDB.Claim.PAGE_LIMIT_REACHED);
    }

    @Test
    void looksAgainWhenTheUrlWasClaimedMeanwhile() {
        when(dynamoDb.getItem(any(Consumer.class))).thenReturn(unclaimed(), claimedBy("m2"));
        when(dynamoDb.transactWriteItems(any(Consumer.class))).thenThrow(cancelled("ConditionalCheckFailed", "None"));

        assertThat(state.claim(URL, "m1", 100)).isEqualTo(CrawlStateDDB.Claim.ALREADY_SEEN);
    }

    @Test
    void retriesAfterACollisionOnThePageCounter() {
        reads(unclaimed());
        when(dynamoDb.transactWriteItems(any(Consumer.class)))
            .thenThrow(cancelled("None", "TransactionConflict"))
            .thenReturn(TransactWriteItemsResponse.builder().build());

        assertThat(state.claim(URL, "m1", 100)).isEqualTo(CrawlStateDDB.Claim.CLAIMED);

        verify(dynamoDb, times(2)).transactWriteItems(any(Consumer.class));
    }

    @Test
    void givesUpWhenTheCollisionsGoOn() {
        reads(unclaimed());
        when(dynamoDb.transactWriteItems(any(Consumer.class))).thenThrow(cancelled("None", "TransactionConflict"));

        assertThatThrownBy(() -> state.claim(URL, "m1", 100)).isInstanceOf(CrawlStateDDB.UnavailableException.class);

        verify(dynamoDb, times(CrawlStateDDB.MAX_ATTEMPTS)).transactWriteItems(any(Consumer.class));
    }

    @Test
    void claimsNothingWhenNoPagesAreAllowed() {
        reads(unclaimed());

        assertThat(state.claim(URL, "m1", 0)).isEqualTo(CrawlStateDDB.Claim.PAGE_LIMIT_REACHED);

        verify(dynamoDb, never()).transactWriteItems(any(Consumer.class));
    }

    @Test
    void reportsDynamoDbFailuresAsUnavailable() {
        when(dynamoDb.getItem(any(Consumer.class)))
            .thenThrow(SdkClientException.builder().message("connection refused").build());

        assertThatThrownBy(() -> state.isSeedHost("example.com"))
            .isInstanceOf(CrawlStateDDB.UnavailableException.class)
            .hasMessageContaining("connection refused");
    }

    @Test
    void passesAnInterruptOnAsItIs() {
        when(dynamoDb.getItem(any(Consumer.class))).thenThrow(AbortedException.builder().build());

        assertThatThrownBy(() -> state.claim(URL, "m1", 100)).isInstanceOf(AbortedException.class);
    }

    @Test
    void queuesBehindStartsAlreadyReservedForTheHost() {
        when(dynamoDb.updateItem(any(Consumer.class))).thenReturn(previousStart(NOW.toEpochMilli() + 300));

        assertThat(state.reserveStart("example.com", Duration.ofMillis(500))).isEqualTo(Duration.ofMillis(300));
    }

    @Test
    void startsAtOnceWhenTheHostIsFree() {
        when(dynamoDb.updateItem(any(Consumer.class)))
            .thenThrow(ConditionalCheckFailedException.builder().build())
            .thenReturn(UpdateItemResponse.builder().build());

        assertThat(state.reserveStart("example.com", Duration.ofMillis(500))).isEqualTo(Duration.ZERO);
    }

    private void reads(final GetItemResponse response) {
        when(dynamoDb.getItem(any(Consumer.class))).thenReturn(response);
    }

    private static GetItemResponse unclaimed() {
        return GetItemResponse.builder().build();
    }

    private static GetItemResponse claimedBy(final String claimant) {
        return GetItemResponse.builder().item(Map.of("claimedBy", AttributeValue.fromS(claimant))).build();
    }

    private static UpdateItemResponse previousStart(final long millis) {
        return UpdateItemResponse
            .builder()
            .attributes(Map.of("nextStart", AttributeValue.fromN(Long.toString(millis))))
            .build();
    }

    private static TransactionCanceledException cancelled(final String claim, final String counter) {
        return TransactionCanceledException
            .builder()
            .cancellationReasons(
                List
                    .of(
                        CancellationReason.builder().code(claim).build(),
                        CancellationReason.builder().code(counter).build()
                    )
            )
            .build();
    }
}
