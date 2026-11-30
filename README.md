# ungoliant-crawler

*She lurks in the markup and catches every `<a href>`.*

A producer/consumer web link extractor, built as Spring Boot services that talk over AWS SQS and
S3 (emulated locally by LocalStack).

> **Status:** complete and verified end to end (see [The test site](#the-test-site)).
> The sections below record the design decisions and the questions still open.

## TL;DR

- **What:** `ungoliant-hunter` (producer) fetches pages concurrently and puts them on a queue; `ungoliant-digester`
  (consumer) extracts their links and logs them against each URL, then sends them back so they get crawled too, within
  limits; `ungoliant-sentinel` turns any failure into an email for a human. They talk over SQS, with the HTML in S3.
- **Run it** (Java 21 and Docker): `./gradlew clean bootJar && docker compose up --build`, then
  `docker compose logs ungoliant-digester` to see each page's links. It crawls a local test site with a
  [known expected result](#expected-result), so no internet is needed.
- **Test it:** `./gradlew build` runs the format check and 116 unit tests.
- **Understand it:** [Requirements](#requirements) maps each requirement to the code;
  [Design decisions](#design-decisions) explains the choices.

## Contents

- [Architecture](#architecture)
- [How to run](#how-to-run)
- [Tech stack](#tech-stack)
- [Testing](#testing)
- [Requirements](#requirements)
- [Other enhancements](#other-enhancements)
- [Design decisions](#design-decisions)
- [Open questions](#open-questions)
- [Known issues](#known-issues)
- [Production considerations](#production-considerations)
- [Future work](#future-work)
- [The test site](#the-test-site)
- [Real-web run](#real-web-run)
- [Project layout](#project-layout)
- [Code structure](#code-structure)

## Architecture

Three Spring Boot services share nothing but queues and a bucket. Each runs on its own and scales independently.

```
   ungoliant-hunter seed urls.txt    (command line: posts the URLs to SQS: page-links, then exits)
          │
          ▼
    ┌────────────────────┐   SQS: pages (S3 key)    ┌────────────────────┐
    │  ungoliant-hunter  │ ───────────────────────► │ ungoliant-digester │ ──► service log
    │      producer      │ ◄─────────────────────── │      consumer      │     (source → links)
    └────────────────────┘     SQS: page-links      └────────────────────┘
       │    │               (one link per message)     │    │
       │    └─► writes HTML to S3: pages/              │    └─► reads HTML from S3: pages/
       │                                               │
       ▼ fetch fails                                   ▼ parse fails
   S3: errors/ + SQS: failed-fetches           S3: errors/ + SQS: failed-parses
                   │                                      │
                   └──────────────────┬───────────────────┘
                                      ▼
                ungoliant-sentinel: "emails" a human (logged)
```

### Services

Any number of ungoliant-hunter instances can run side by side: they share their crawl state in DynamoDB (D20).

| Service | Role |
|---|---|
| `ungoliant-hunter` | **Producer.** A long-running service whose workers take links from `page-links` one at a time, fetch the pages concurrently, store the markup in S3 and post a small message to SQS. The same jar has a command-line **seed mode** (`java -jar ungoliant-hunter.jar seed <url-file>`) that posts a file's URLs to `page-links` and exits. |
| `ungoliant-digester` | **Consumer.** A long-running service whose workers take fetched pages from `pages`, read the markup from S3, extract the hyperlinks, log them against the source URL and send them back to ungoliant-hunter. |
| `ungoliant-sentinel` | **Alerter.** Reads the failure queues, fetches the error dump from S3 and composes an email to a human. The email is written to the log rather than sent, since no mail server is configured. Like a sentry, it keeps watch on the failure queues and raises the alarm. It sees only reported failures, so it would not notice another service stopping. |

### Life of a URL

1. **Seeding.** `ungoliant-hunter seed urls.txt` reads the file and posts one `PageLink` message per URL to
   `page-links`, then exits.
2. **Admission.** A free ungoliant-hunter worker receives one message and offers its link to the crawl policy (D6):
   already fetched, too deep, over the page cap or (optionally) off-domain links are dropped here. An accepted URL is
   claimed in DynamoDB, so no other worker or instance fetches it (D20). The message stays on the queue, hidden from
   other consumers, while the worker works on it (D19).
3. **Fetching.** The worker waits for a per-host slot and for the host's next start time, shared by all instances
   (D12), then fetches the page. Non-HTML responses are skipped.
4. **Hand-over.** The HTML goes to S3 under `pages/<sha256(url)>.html`; a `Page` message with the URL, depth, S3 key,
   HTTP status and content type goes to `pages` (claim check, D2).
5. **Parsing.** A free ungoliant-digester worker receives the message, reads the HTML from S3, extracts the links with
   jsoup and logs `source -> N links: [...]`. It deletes the message once the links have been sent back or the failure
   reported.
6. **Feedback.** ungoliant-digester posts one `PageLink` message per link back to `page-links` (in batches of 10, with
   the link's host as message group); ungoliant-hunter fetches them one level deeper than the page they came from. Once
   the worker from step 2 has published, skipped or reported its page, it deletes that page's message. The loop
   continues at step 2 until the crawl limits stop it.
7. **Failures.** A failed fetch (ungoliant-hunter) or parse (ungoliant-digester) writes a full error dump to S3 under
   `errors/<service>/...` and posts a `FailureReport` to `failed-fetches` or `failed-parses`. ungoliant-sentinel picks
   it up, loads the dump and "emails" a human. The failure affects that URL only.

### Queues and storage

| Queue | Producer | Consumer | Message (JSON) |
|---|---|---|---|
| `page-links` | ungoliant-hunter (seed mode), ungoliant-digester | ungoliant-hunter | `PageLink`: `url`, `depth`; ungoliant-digester sets the message group id to the URL's host |
| `pages` | ungoliant-hunter | ungoliant-digester | `Page`: `url`, `depth`, `s3Key`, `httpStatus`, `contentType`, `fetchedAt` |
| `failed-fetches` | ungoliant-hunter | ungoliant-sentinel | `FailureReport`: `url`, `service`, `stage`, `reason`, `s3Key`, `occurredAt` |
| `failed-parses` | ungoliant-digester | ungoliant-sentinel | `FailureReport` (as above) |

| S3 prefix (bucket `ungoliant-crawler`) | Written by | Read by |
|---|---|---|
| `pages/<sha256(url)>.html` | ungoliant-hunter | ungoliant-digester |
| `errors/<service>/<sha256(url)>-<millis>.txt` | ungoliant-hunter, ungoliant-digester | ungoliant-sentinel |

| DynamoDB table | Used by | Items |
|---|---|---|
| `crawl-state` | ungoliant-hunter | One per claimed URL (with the message that claimed it), seed host and throttled host, and one counting the pages |

Each service owns its copy of these message classes; the JSON is the contract between them (D13).

### Concurrency and isolation

- **Between services:** ungoliant-hunter, ungoliant-digester and ungoliant-sentinel are separate processes connected
  only by queues, so producer and consumer run concurrently by construction.
- **Scaling out:** every service can run as several instances, which take messages from the same queues. The digester
  and the sentinel keep no state between messages; the hunters share their crawl state in DynamoDB, so the crawl limits
  apply to all of them together (D20). See [Running more than one instance](#running-more-than-one-instance).
- **Inside ungoliant-hunter and ungoliant-digester:** a fixed number of workers (10 in each instance), repeating tasks
  on a dedicated scheduler, each take one message from their queue, handle it and only then delete it; the next run
  starts 100 ms later. So the backlog stays in SQS and the worker count caps the pages each instance fetches or parses
  at once (D19). ungoliant-hunter applies per-host limits on top (D12): request starts 500 ms apart across all
  instances, and 2 at once in each.
- **Inside ungoliant-sentinel:** each failure queue has a listener thread that long-polls SQS and handles messages one
  by one.
- **Between messages:** each message is handled in isolation. A failure affects that message alone, and the message is
  deleted so it cannot block the queue. It stays queued only if a shutdown interrupts the work, or if ungoliant-hunter
  cannot use its crawl state (D14).
- **Idle:** when a queue is empty its consumer simply waits; services never exit on their own (D4).

## How to run

### Prerequisites

- **Java 21** (the Gradle wrapper downloads Gradle itself)
- **Docker** with Docker Compose
- Port **4566** free (LocalStack)

### Quick start

```bash
./gradlew clean bootJar      # build the three service jars (the Docker images copy them)
docker compose up --build    # LocalStack, the test site, ungoliant-hunter, ungoliant-digester and ungoliant-sentinel
```

`docker compose up` starts:

| Container | What it does |
|---|---|
| `localstack` | SQS, S3 and DynamoDB. An init script ([`localstack/init-aws.sh`](localstack/init-aws.sh)) creates the bucket, the four queues and the `crawl-state` table; the services wait until it has finished. |
| `test-site` | The nginx [test site](#the-test-site) under `site-a.test` and `site-b.test`. |
| `ungoliant-hunter`, `ungoliant-digester`, `ungoliant-sentinel` | The three services. |
| `ungoliant-hunter-seed` | One-off: ungoliant-hunter in seed mode, posting [`seeds/test-site.txt`](seeds/test-site.txt), then it exits. |

Within a few seconds the run reaches the [expected result](#expected-result). To watch it:

```bash
docker compose logs -f ungoliant-digester      # each parsed page and its links
docker compose logs ungoliant-hunter | grep -E "Fetched|Skipped|Fetch failed"
docker compose logs ungoliant-sentinel         # the failure emails
```

Stop and remove everything (including LocalStack's data):

```bash
docker compose down -v
```

### Running more than one instance

```bash
docker compose up --build --scale ungoliant-hunter=2 --scale ungoliant-digester=2
```

The crawl limits (D6) apply to all the hunters together.

The crawl state lasts as long as the stack. Restarting a hunter does not reset it, so a URL already fetched is not
fetched again and the page cap stays used. `docker compose down -v` clears it.

### Crawling the real web

[`seeds/real-web.txt`](seeds/real-web.txt) seeds Wikipedia, example.com, an httpbin.org 404 and an unknown host.
It needs internet access and its results change over time. With the stack running:

```bash
docker compose run --rm ungoliant-hunter-seed seed /seeds/real-web.txt
```

Any seed file can be posted to a running crawl the same way; put it in `seeds/`, which is mounted into the
container.

### Running a service outside Docker

Each service defaults to LocalStack on `localhost:4566`, so it can run from the IDE or the command line next to a
Dockerised LocalStack:

```bash
docker compose up -d localstack
java -jar ungoliant-digester/build/libs/ungoliant-digester-0.1.0-SNAPSHOT.jar
java -jar ungoliant-hunter/build/libs/ungoliant-hunter-0.1.0-SNAPSHOT.jar seed seeds/real-web.txt
```

The test site's host names only resolve inside the Compose network, so use real-web seeds from outside it.

### Configuration

Settings live in each service's `src/main/resources/application.yml`. Any of them can be overridden with an
environment variable in the usual Spring Boot way (in `docker-compose.yml` under `environment:`, or in the shell
when running a jar):

| Setting | Environment variable | Default |
|---|---|---|
| AWS endpoint (LocalStack) | `AWS_ENDPOINT` | `http://localhost:4566` |
| Max depth from a seed | `HUNTER_MAX_DEPTH` | `1` |
| Max pages per run | `HUNTER_MAX_PAGES` | `100` |
| Only follow the seeds' hosts | `HUNTER_SAME_DOMAIN_ONLY` | `false` |
| Workers, i.e. concurrent fetches in total | `HUNTER_MAX_CONCURRENT_FETCHES` | `10` |
| Concurrent fetches per host | `HUNTER_MAX_CONCURRENT_PER_HOST` | `2` |
| Gap between requests to one host | `HUNTER_MIN_INTERVAL_PER_HOST` | `500ms` |
| HTTP request timeout | `HUNTER_REQUEST_TIMEOUT` | `15s` |
| Long-poll wait on `page-links`, in seconds | `HUNTER_QUEUES_PAGE_LINKS_WAIT_SECONDS` | `20` |
| DynamoDB table for the crawl state | `HUNTER_CRAWL_STATE_TABLE` | `crawl-state` |
| Workers, i.e. pages parsed at once | `DIGESTER_MAX_CONCURRENT_PAGES` | `10` |
| Long-poll wait on `pages`, in seconds | `DIGESTER_QUEUES_PAGES_WAIT_SECONDS` | `20` |
| Alert email recipient | `SENTINEL_RECIPIENT` | `ops@ungoliant-crawler.example` |

### Tests and formatting

```bash
./gradlew test               # unit tests, no Docker needed
./gradlew build              # compile, format check and tests
./gradlew spotlessApply      # fix formatting
```

Formatting is enforced by [Spotless](https://github.com/diffplug/spotless): the Eclipse formatter for Java (profile
in `eclipse-code-format.xml`) plus import ordering and unused-import removal, the Eclipse Groovy formatter for the
Gradle files, and whitespace rules for the rest. `./gradlew build` fails on unformatted code or wildcard imports.

### Troubleshooting

| Symptom | Cause and fix |
|---|---|
| LocalStack exits with "License activation failed" | A newer LocalStack image needs an auth token. Keep the pinned `4.14.0` (D8). |
| A service fails at startup with `QueueDoesNotExistException` | It started before LocalStack created the queues, or a queue name is misspelt. Under Compose the services wait for LocalStack; outside it, start LocalStack first. |
| ungoliant-hunter logs "Crawl state unavailable" | DynamoDB cannot be reached or the `crawl-state` table is missing. The links stay queued and are retried (D14). |
| A re-seeded URL is not fetched again | The crawl state still holds it. `docker compose down -v` clears it. |
| Code changes don't show up in Docker | The images copy the jars from `*/build/libs`; run `./gradlew bootJar` before `docker compose up --build`. |
| `port is already allocated` for 4566 | Another LocalStack is running; stop it or free the port. |

## Tech stack

| Area | Choice |
|---|---|
| Language and runtime | Java 21 (virtual threads for `@Async` work in ungoliant-sentinel) |
| Framework | Spring Boot 4.1.1, Jackson 3 for JSON |
| Boilerplate | Lombok 1.18.46 (`@Slf4j`), compile time only |
| Build | Gradle 9.6.1 (Groovy DSL, wrapper included), multi-project |
| AWS | AWS SDK for Java v2 (2.59.10): SQS, S3 and DynamoDB |
| HTML parsing | jsoup 1.24.1 |
| HTTP fetching | The JDK's `java.net.http.HttpClient` |
| Local AWS | LocalStack 4.14.0 (pinned, D8) |
| Test site | nginx 1.30.8 (alpine) |
| Containers | Docker Compose; services run on `eclipse-temurin:21-jre` |
| Tests | JUnit 5, Mockito, AssertJ (via `spring-boot-starter-test`) |
| Formatting | Spotless 8.12.0 with the Eclipse JDT formatter 4.41 |

## Testing

### Unit tests: 116, run by `./gradlew test` with no Docker

Fetching is tested against a small HTTP server started inside the test (`TestHttpServer`); S3, SQS and DynamoDB are
replaced by Mockito mocks, either of the store and queue classes or of the AWS SDK clients.

| Service | Tests | What they cover |
|---|---|---|
| ungoliant-hunter | 80 | URL normalisation (case, fragments, non-ASCII, illegal characters, IDN hosts, rejected schemes); seed file parsing (including a BOM); the seed command (one message per URL at seed depth, in order, exit codes); the `page-links` queue (JSON sent, one message per long poll, deleted after success, failure or when unreadable, kept when the worker is interrupted or the crawl state is unavailable); the crawl state (claiming a URL and counting it in one transaction, the same message claiming again, the page limit, collisions and retries, outages, interrupts, shared spacing); the listener (one repeating task per worker) and its scheduler (one named thread per concurrent fetch); the handler (one level deeper, seeds at depth 0, unusable links ignored); crawl limits (no URL twice, depth, page cap, same-domain); per-host throttle (concurrency, waiting for the reserved start, independence of hosts); the fetcher (HTML, non-HTML skipped, 404, timeout, refused connection); the crawler (S3 + queue hand-over, one failure not affecting others, error dumps, storage outage, crawl state outage). |
| ungoliant-digester | 31 | Link extraction (relative and absolute links, `<base href>`, fragments and duplicates, ignored schemes, illegal characters and IDN hosts, broken markup, charset from the header or the page); the page handler (one message per link, missing markup, unsent links reported, an unreadable message reported and the next page still working, a page abandoned at shutdown not reported); the `pages` queue (one message per long poll; deleted after success, a failure, an `Error` or when unreadable; kept when the worker is interrupted); the `page-links` queue (batches of 10 with the host as group id, a failed batch not stopping the others, sending stopped by a shutdown); the listener (one repeating task per worker) and its scheduler (one named thread per concurrent page). |
| ungoliant-sentinel | 5 | The alert email (with the dump, dump missing, no dump stored); app wiring; `@Async` on the virtual-thread executor. |

Each service also has a Spring context test to check the wiring: ungoliant-hunter and ungoliant-digester start against a
stubbed SQS client and begin polling (ungoliant-hunter is also started in seed mode); ungoliant-sentinel starts with its
queue listeners off.

### End-to-end: the test site

`docker compose up` runs the whole system against the local [test site](#the-test-site), whose
[expected result](#expected-result) is known exactly: 5 pages fetched and parsed, 1 skipped, 3 failures, 3 emails.
This is currently checked by hand from the logs.

### End-to-end: two hunters

Checked by hand with `--scale ungoliant-hunter=2`:

| Check | Result |
|---|---|
| Test site, default limits | The [expected result](#expected-result); no URL fetched twice |
| Page cap of 4 | 4 pages claimed and fetched in total |
| Same domain only, with the second hunter never receiving a seed | It followed links on the seed's host and none to the other host |
| 20 URLs on one host, seeded twice | Each fetched once, by both hunters, over 9.3 s: about 0.5 s apart |
| Both hunters killed while fetching 3 URLs | All 3 were delivered again and finished |
| `crawl-state` table removed, then recreated | The link stayed queued and was fetched afterwards |

### Not covered yet

- Several classes that talk to AWS (the S3 stores, the queue classes that only send failure reports and pages, and
  ungoliant-sentinel's polling loop) have no automated tests; they are only exercised by the end-to-end run. A
  Testcontainers test against LocalStack would cover them and automate the end-to-end check.
- The conditions on the DynamoDB writes are only exercised against LocalStack, in the runs by hand.
- The throttle tests measure real time, with some margin; on a very slow machine they could fail occasionally.
- Shutdown behaviour (see [Known issues](#known-issues)).

## Requirements

What the system has to do, and how it does it.

| ID | Requirement | How it is met |
|---|---|---|
| R1 | Take a list of web page addresses as input (for example, from a file). | `ungoliant-hunter seed <url-file>` reads the file (one URL per line) and puts the URLs on `page-links`, where the ungoliant-hunter service picks them up along with the links ungoliant-digester finds (D15). |
| R2 | Download the HTML of each page and pass it on through a message queue. | ungoliant-hunter fetches each page, stores the HTML in S3 and puts a pointer to it on the `pages` queue (D2). |
| R3 | A separate component takes pages from the queue, finds the hyperlinks on each, and reports them against the page they came from. | ungoliant-digester reads each page from S3, extracts the `a[href]` links with jsoup and logs them against the source URL. |
| R4 | The extracting component keeps working for as long as there are pages queued or still being downloaded. | ungoliant-digester is a long-running service; when the queue is empty its workers wait for more (D4). |
| R5 | Downloading pages and link extraction run in parallel. | ungoliant-hunter and ungoliant-digester are separate processes connected by queues. ungoliant-hunter's 10 workers fetch in parallel, within per-host limits, and ungoliant-digester's 10 workers parse in parallel (D12, D19). Both can run as several instances (D20). |
| R6 | Errors in downloading pages or in link extraction do not stop further processing. | Every fetch and every message is handled on its own; a failed fetch or parse is dumped to S3 and reported on a failure queue for that page only (D3, D14). A message that ungoliant-hunter or ungoliant-sentinel cannot read is logged and dropped. While the crawl state is unavailable, links wait on the queue (D14). |
| R7 | The code has unit tests. | 116 tests across the three services; see [Testing](#testing). |

## Other enhancements

### Built, beyond the requirements

| Enhancement | Where |
|---|---|
| Markup kept in S3, only a pointer on the queue, so page size never hits the SQS message limit | D2 |
| Failures dumped to S3 and posted to failure queues; ungoliant-sentinel turns them into emails for a human | D3, D11 |
| Feedback loop: discovered links are crawled too, within limits (depth, page count, same-domain, no URL twice) | D5, D6 |
| Politeness per host: concurrent-request cap and a minimum interval between requests | D12 |
| Non-HTML responses (PDFs, images) are skipped without downloading the body | ungoliant-hunter `PageFetcher` |
| A command-line seed mode, so URLs can be added to a running crawl | D15 |
| A local test site giving the same, known result on every run | D16 |
| Enforced code formatting (Spotless) as part of the build | [Tests and formatting](#tests-and-formatting) |

### Proposed: honour robots.txt

**The code deliberately ignores robots.txt** (D17): it is not part of the [requirements](#requirements), so
ungoliant-hunter fetches any URL its crawl limits allow. Every established crawler (crawler4j, Scrapy, Colly, Nutch)
follows robots.txt by default, so it is the first enhancement to add. The plan:

1. **Library:** [crawler-commons](https://github.com/crawler-commons/crawler-commons) (Apache 2.0, the robots.txt
   parser behind Apache Nutch and StormCrawler; `SimpleRobotRulesParser` follows RFC 9309). Copying crawler4j's
   parser was considered and rejected: it is unmaintained since 2018 and predates the RFC.
2. **Fetch once per host:** ungoliant-hunter fetches `<scheme>://<host>/robots.txt` the first time it meets a host and
   caches the parsed rules; a missing file (404) means everything is allowed.
3. **Check before fetching:** a disallowed URL is skipped and logged, like a non-HTML response; it is not a failure,
   so it does not email anyone.
4. **Crawl-delay:** if a site sets `Crawl-delay` longer than our per-host interval (D12), `HostThrottle` uses the
   site's value for that host.
5. **Testing:** a `robots.txt` on the test site that disallows one page, so the end-to-end run shows a URL being
   skipped; unit tests for the cache, the check and the delay.

## Design decisions

| # | Decision | Rationale |
|---|---|---|
| D1 | **Spring Boot 4 / Java 21 services in one Gradle multi-project repo** (`ungoliant-hunter`, `ungoliant-digester`, `ungoliant-sentinel`), connected by SQS. | The producer/consumer split (R2, R3) maps onto independently deployable services; a real queue makes the concurrency genuine. |
| D2 | **Markup is stored in S3; queue messages carry only essential info** (URL, S3 key, fetch time, HTTP status, content type). | Pages can exceed the SQS message size limit. This is the claim-check pattern. |
| D3 | **Failures are dumped to S3 and posted to a dedicated queue**: `failed-fetches` (ungoliant-hunter) and `failed-parses` (ungoliant-digester). | A failed URL never blocks the others, and the error is kept for inspection or replay. |
| D4 | **Both services are long-running.** "Consumer reads until the queue is empty" is read as *stop processing*, not *exit the app*. | Matches how an SQS consumer is normally run; no end-of-batch signal is needed. |
| D5 | **Feedback loop:** ungoliant-digester sends discovered links back to ungoliant-hunter, which fetches them. The seed file is only the starting point. | Turns the extractor into a bounded crawler. |
| D6 | **Crawl limits**, all configurable: skip already-fetched URLs (fragment stripped, http/https only), maximum depth (default 1), maximum pages per run (default 100), optional same-domain-only (default off). | Without limits the loop would crawl indefinitely. The default values are open to review (OQ1). |
| D7 | **One message per discovered link.** ungoliant-digester sets the link's host as message group id and batches 10 links per `SendMessageBatch` call; the seed command sends its URLs one at a time, without a group id. | One message is one unit of work, so ungoliant-hunter can delete it exactly when that link is done (D19). The group id turns on SQS fair queues: when one host floods the queue, messages for other hosts are delivered first, so workers don't all wait on one busy host's politeness limit. Domains are compared by exact host name (`www.bbc.co.uk` ≠ `bbc.co.uk`). Fair delivery is not confirmed in LocalStack, which accepts and returns the group id. |
| D8 | **Local AWS is LocalStack 4.14.0, pinned.** | The latest LocalStack image refuses to start without an account auth token; 4.14.0 is the last community release that runs without one, so no sign-up is needed to run it. |
| D9 | **The queues are unbounded: old entries are never trimmed.** | SQS has no size-based eviction, and trimming in code would need a rule for which entries to drop, when, and how to report the loss. The crawl limits (D6) already bound how much work enters the system. |
| D10 | **AWS SDK v2 is used directly** rather than Spring Cloud AWS. | Avoids a compatibility question with Spring Boot 4 and keeps receive/delete handling explicit. |
| D11 | **ungoliant-sentinel is built, but only logs the email.** The `EmailSender` class writes the email to the log; real delivery (SMTP, SES) would replace the body of its `send` method. | Shows the full failure path end to end without configuring a mail server. There is no interface: it would have a single implementation (see [Code structure](#code-structure)). |
| D12 | **Per-host politeness limits in ungoliant-hunter:** a minimum interval between request starts to the same host (default 500 ms) across all instances, and at most N concurrent requests to one host in each instance (default 2). The workers cap the total (D19). | A crawler should not hammer a single site. The shared start time keeps the request rate to a host the same however many hunters run; shared concurrency slots would need expiry for hunters that die. Defaults reviewed with OQ1. |
| D13 | **Each service owns its copy of the message classes and AWS wiring** instead of sharing a common module. | Keeps the services independently deployable; the JSON on the queue is the contract. The duplication is small. |
| D14 | **Every message is deleted after its handler runs, even if the handler failed.** Handlers report their own failures (D3). Two exceptions leave a message on the queue: a worker whose thread is interrupted (D19), and an ungoliant-hunter worker that cannot use the crawl state (D20), which also pauses for 2 s. | There is no dead-letter queue, so a message that always fails would otherwise be redelivered forever. An outage of the crawl state says nothing about the link, so dropping it would lose it; the pause stops the workers running through the backlog. SQS may still deliver a message twice. A repeated `page-links` message keeps its message id, so its claim is accepted (D20) and the URL is fetched again; the page is counted once and the repeated links are dropped, but a failed fetch may be reported twice. |
| D15 | **Seeding is a command-line mode of the ungoliant-hunter jar** (`java -jar ungoliant-hunter.jar seed <url-file>`) that posts the URLs to `page-links` and exits; the ungoliant-hunter service only listens to queues. Seeds are sent as `PageLink` messages, one per URL, with depth −1 (set by `PageLink.seed`) so the service fetches them at depth 0. | URLs can be added to a running crawl at any time without restarting the service, and there is only one way in. Reusing `page-links` avoids an extra queue; a link's depth is that of the page it was found on, so −1 places a seed one level above depth 0. Seed mode wires no crawler, handler or listener. |
| D16 | **A local nginx test site is the default crawl target**; the real-web seeds are kept for a live demo. | Real sites are slow, change and need internet, so their results can't be checked. The test site gives the same, known result on every run, and each page tests one behaviour. |
| D17 | **ungoliant-hunter ignores robots.txt.** | It is not part of the [requirements](#requirements), so it is left out. A real crawler should honour it; the plan is under [Other enhancements](#other-enhancements). |
| D18 | **`@Async` is enabled in every service.** ungoliant-sentinel's `AsyncConfig` provides a virtual-thread executor (threads named `ungoliant-sentinel-async-N`, 5 s drain at shutdown) and a handler that logs exceptions from `void` `@Async` methods; ungoliant-hunter's and ungoliant-digester's define the schedulers their workers run on (D19). | In ungoliant-sentinel any bean can run work asynchronously without blocking a queue listener, and the executor is handed to Spring explicitly, so it is never confused with another executor bean. Nothing uses `@Async` yet. |
| D19 | **ungoliant-hunter and ungoliant-digester consume their queues with repeating tasks on their own schedulers.** Once the application is ready, one task per worker is scheduled on a `ThreadPoolTaskScheduler` with as many threads: `max-concurrent-fetches` in ungoliant-hunter (threads `page-links-N`) and `max-concurrent-pages` in ungoliant-digester (`pages-N`), both 10 by default. Each run long-polls for one message, handles it on the same thread and then deletes it; the next run starts 100 ms later. `page-links` has a 120 s visibility timeout; `pages` keeps the default 30 s. | The backlog stays in SQS instead of in a service's memory, so work in progress is not lost if a service crashes: its messages are redelivered. The worker count caps the work in progress, and workers only take work they can do (backpressure), so several instances can share a queue (D20). The scheduler owns the threads and the repetition, so there is no hand-written polling loop. The longer timeout on `page-links` covers waiting for a host slot plus the request timeout. |
| D20 | **The crawl state is shared in DynamoDB** (table `crawl-state`, class `CrawlStateDDB`): claimed URLs, the page count, seed hosts and each host's next start time. A URL is claimed and counted in one transaction, recording the SQS message id; the same message may claim it again. The state is never expired. | Several hunters then apply the crawl limits as one, and restarts keep them. Conditional writes make each change atomic without locks. The message id lets a link survive a hunter that dies after claiming it: the redelivered message is accepted, while other messages for the URL are not. DynamoDB comes with LocalStack. Host start times assume the instances' clocks agree. |

## Open questions

| # | Question | Current leaning |
|---|---|---|
| OQ1 | Are the crawl limit and politeness defaults (D6, D12) right? In the [real-web run](#real-web-run), 63 of the 89 pages came from `en.wikipedia.org`, because the first big page's links fill most of the page cap. | Review with the real-web results. Options: lower max pages per host, or fetch breadth-first across hosts. |
| OQ2 | Treat `www.example.com` and `example.com` as the same site? Doing it properly needs the public-suffix list. | Exact host for now. |
| OQ3 | Some failure reasons are vague: an unknown host is reported only as `ConnectException`, because the JDK gives no message. Should the reason include the underlying cause? | Small improvement; full detail is already in the S3 dump. |

## Known issues

| Issue | Impact |
|---|---|
| **The link backlog drains slowly.** ungoliant-hunter receives one message at a time and pauses 100 ms between runs, so 10 workers handle fewer than 100 messages a second, including links the crawl limits then drop. | In the [real-web run](#real-web-run) more than 40,000 messages were still queued when the page cap was reached, and drained at about 85 a second. Seeds added meanwhile may wait behind them. |
| **ungoliant-hunter and ungoliant-digester flood the log while SQS is unavailable.** Each worker retries 100 ms after a failed receive and every failure is logged with its stack trace. | With LocalStack stopped for 15 s, ungoliant-hunter logged 248 stack traces (15,000 lines) and ungoliant-digester 167 (11,800 lines); ungoliant-sentinel, which waits 2 s between retries, logged 22 one-line warnings. All three recovered by themselves. |
| **ungoliant-hunter and ungoliant-digester are slow to stop.** Shutdown waits for the workers' current tasks, including a 20 s long poll: idle, and given 60 s, ungoliant-hunter took 18 s to exit and ungoliant-digester 16 s. | A plain `docker compose stop` killed both after 3 s on the test machine. Work cut short by a kill stays queued and is redelivered after the visibility timeout. |
| **Stopping ungoliant-hunter does not interrupt fetches in progress.** In a test they ran on after the stop signal until they timed out, were reported as failures and their messages deleted. | Those links are not retried. |
| **ungoliant-sentinel can be slow to stop.** The SQS client ignores thread interrupts during a 20 s long poll, so `stop()` gives up after 5 s and the client is closed under the waiting thread. | An idle ungoliant-sentinel took between 0.3 s and 5.3 s to exit. A message received by that poll is redelivered later. Fix options in [TODO.md](TODO.md). |
| **One big site can use up most of the page cap** (OQ1). | In the real-web run, 63 of the 89 pages came from `en.wikipedia.org`. |
| **Domains are compared by exact host** (OQ2). | `www.example.com` and `example.com` count as different sites for grouping, politeness and same-domain-only. |
| **Some failure reasons are vague** (OQ3). | An unknown host is reported as just `ConnectException`; the S3 dump has the full stack trace. |
| **The crawl state is never cleared.** | Once the page cap is used, new seeds are rejected until the stack is removed or the table is cleared. |
| **Concurrent requests per host are limited per instance.** | With N hunters, a slow host can have up to 2 × N requests in progress, although they still start 500 ms apart. |
| **Every page claim updates one counter item.** | Many instances would collide on it and retry; the page cap would need a split counter to scale far. |
| **A message that fails is deleted, not retried** (D14). | No dead-letter queue: the failure is reported to ungoliant-sentinel, but the message cannot be replayed from SQS. |
| **SQS delivers at least once.** | A page can occasionally be parsed twice; its links are then offered twice, and the claim on each URL (D20) drops the repeats. |
| **robots.txt is ignored** (D17). | It is not part of the requirements; see the proposal under [Other enhancements](#other-enhancements). |

## Production considerations

What would change to run this on real AWS:

- **Credentials:** no change in code. Set `AWS_ENDPOINT` to an empty value (`AWS_ENDPOINT=`): the services then use the
  default AWS credential chain, so an IAM role per service (least privilege: each queue, S3 prefix and table it needs)
  is enough. Left unset, it defaults to LocalStack on `localhost:4566`.
- **Dead-letter queues** with a redrive policy instead of deleting failed messages (D14), so they can be replayed.
- **S3 lifecycle rules** to expire `pages/` and `errors/` after a few days.
- **Scaling:** all three services scale out (more instances on the same queue). The hunter's limits on shared state are
  listed under [Known issues](#known-issues).
- **Per-host ordering or exclusivity:** ungoliant-digester already sets the host as message group id on the standard
  `page-links` queue (fair delivery, D7). A FIFO queue with the same group ids would go further: at most one message per
  host in flight, so per-host concurrency of 1 without any concurrency state, shared across ungoliant-hunter instances,
  at the cost of FIFO throughput limits.
- **Observability:** metrics for pages fetched, skipped and failed, queue depth and fetch latency (Spring Boot
  Actuator + Micrometer), and a correlation id carried through the messages for tracing.
- **Real email** through SES in ungoliant-sentinel's `EmailSender`, with rate limiting so a broken site doesn't flood a
  mailbox.
- **Images:** build the jars inside a multi-stage Dockerfile instead of copying locally built jars.
- **Shutdown:** fix the shutdown issues in [Known issues](#known-issues) so deployments drain cleanly.

## Future work

Not done, roughly in order of value:

1. **Honour robots.txt** (D17): the plan is under [Other enhancements](#other-enhancements).
2. **Faster draining of the link backlog**: receive several messages at a time, pause only when the queue is empty, or
   stop sending links that can no longer be crawled (see [Known issues](#known-issues)).
3. **Back off after a failed receive** in ungoliant-hunter and ungoliant-digester, so an outage does not flood the log.
4. **Quick, clean shutdown** of all three services (see [Known issues](#known-issues)).
5. **Automated end-to-end and AWS tests** with Testcontainers and LocalStack (see [Testing](#testing)).
6. **Retries with backoff** for failed fetches, and a dead-letter queue.
7. **Fairer use of the page cap** across sites, e.g. a per-host page limit (OQ1).
8. **A bounded queue** that drops the oldest entries when it grows too large (D9), once it is clear which entries to
   drop and how to report them.
9. **Forgetting the crawl state**, so a new crawl can start without removing the stack, e.g. a run id kept with each
   item, or an expiry time.
10. **Per-host concurrency shared across instances** (D12).
11. **A size cap on downloaded pages** (non-HTML responses are already discarded unread).
12. **Real email delivery** in ungoliant-sentinel (D11).
13. **Housekeeping:** expire pages and dumps in S3; optionally write the extracted links to a file as well as the log.

## The test site

[`test-site/`](test-site) is a small static website served by nginx (`nginx:1.30.8-alpine`) under two
host names, `site-a.test` and `site-b.test`, so that cross-domain links and grouping by domain are
exercised. Every page exists to test something:

| Page | Tests |
|---|---|
| `site-a.test/` (seed) | Absolute, relative and fully qualified links; duplicates and `#fragments`; `mailto:`, `javascript:` and same-page anchors (all ignored) |
| `/about.html` | Links back to pages already fetched: nothing is fetched twice |
| `/deep/one.html` → `/deep/two.html` | The depth limit: `two.html` is depth 2 |
| `/broken.html` | Unclosed tags and unquoted attributes still yield links |
| `/files/report.pdf` | Non-HTML is skipped without reading the body |
| `/missing.html`, `/server-error.html` | HTTP 404 and 500: reported, isolated, emailed |
| `site-b.test/` | A second domain, linking back to site A |
| `unknown-host.test` (seed) | A host that does not resolve |

### Expected result

With the default limits (depth 1), every run gives the same result:

| | Count | Which |
|---|---|---|
| Pages fetched and parsed | 5 | site A's home, about, deep/one and broken pages, and site B's home page |
| Skipped (not HTML) | 1 | the PDF |
| Fetch failures, each emailed by ungoliant-sentinel | 3 | 404, 500 and the unknown host |
| Parse failures | 0 | |
| Not fetched (too deep) | 2 | `deep/two.html`, `site-b.test/page.html` |

## Real-web run

A run of `seeds/real-web.txt` with the default limits (depth 1, 100 pages, 2 requests per host, 500 ms
apart), posted to a fresh stack after its automatic test-site seed. The counts leave out the
[test site's](#expected-result); the page cap covers both.

| | Count |
|---|---|
| Pages fetched and stored in S3 by ungoliant-hunter | 89 |
| Fetch failures (the two deliberate ones) | 2 |
| Pages parsed by ungoliant-digester | 89 |
| Parse failures | 0 |
| Emails logged by ungoliant-sentinel | 2 |

These figures were measured with one hunter and with ungoliant-digester processing one page at a time.

The page cap was reached about 40 seconds after seeding. 63 of the fetched pages were on `en.wikipedia.org`
(see OQ1). At that point `page-links` held 43,831 messages, none of which could be fetched any more. About five
and a half minutes after seeding, 19,177 were still queued (see [Known issues](#known-issues)).

## Project layout

```
ungoliant-hunter/    producer: crawl limits, per-host throttle, fetcher, S3/SQS publishing, and the seed command
ungoliant-digester/  consumer: link extraction (jsoup), sending links back, parse failures
ungoliant-sentinel/  alerter: failure listeners, email composition, logging email sender
localstack/          init script creating the bucket, queues and table
seeds/               seed files: the local test site and the real web
test-site/           nginx config and fixture pages for predictable end-to-end runs
```

## Code structure

The services follow the same package rules:

| Package | Holds |
|---|---|
| `config/` | Every `@Configuration` and `@ConfigurationProperties` class, the service's own and the AWS ones. |
| `aws/` | What talks to AWS: one concrete S3 store class named after what it stores; ungoliant-hunter's `CrawlStateDDB` for DynamoDB. In ungoliant-hunter and ungoliant-digester also one `*Queue` class per queue (queue name from properties, queue URL looked up when the class is created), which sends, or receives and deletes, and the message records. |
| `services/<queue>/` | One package per incoming queue: its listener (named after the queue), its handler, and helpers only that handler uses. ungoliant-sentinel's listener also polls, and its message record lives here. A missing queue stops startup. |
| `services/` | Classes shared by more than one part of the service, such as `FailureReporter`. |

And a few class rules:

- No interface with a single implementation. Tests mock the concrete class with Mockito instead of using
  hand-written fakes.
- A helper with a single user is merged into it (e.g. the S3 key methods live in `FailureReporter.reportKey` and
  `Crawler.pageKey`); a helper with several users stays a class in their closest common package
  (`UrlNormalizer` in ungoliant-hunter).
- Tests sit in the same package as the class they test.
- No wildcard imports (enforced by Spotless).

The resulting layouts:

```
ungoliant-hunter                      ungoliant-digester              ungoliant-sentinel
├── config/   (incl. AsyncConfig)     ├── config/                     ├── config/
├── aws/                              ├── aws/                        ├── aws/
│   PageStore, PageLinkQueue,         │   PageStore, PageQueue,       │   DumpStore
│   PageQueue, FailureReportQueue,    │   PageLinkQueue,              └── services/failures/
│   CrawlStateDDB, PageLink, Page,    │   FailureReportQueue,             FailuresListener,
│   FailureReport                     │   Page, PageLink,                 FailureQueueListeners,
└── services/                         │   FailureReport                   FailureNotifier, FailureReport,
    FailureReporter, UrlNormalizer    └── services/                       Email, EmailSender
    ├── pagelinks/                        FailureReporter
    │   PageLinksListener,                └── pages/
    │   PageLinkHandler                       PagesListener, PageHandler,
    │   └── crawl/                            LinkExtractor
    │       Crawler, CrawlPolicy, HostThrottle,
    │       PageFetcher, FetchOutcome, FetchException
    └── seed/
        SeedCommand, SeedLoader
```

One deliberate exception: ungoliant-hunter's crawling classes, used only by the page-links handler, get their own
`crawl/` sub-package instead of crowding `services/pagelinks/`.
