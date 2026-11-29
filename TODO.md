# TODO

## Open: logs flood while SQS is unavailable

Affects `ungoliant-hunter` and `ungoliant-digester`. Each worker is a task that repeats every 100 ms, and nothing in
`PageLinkQueue.consume` or `PageQueue.consume` handles a failed receive. The scheduler logs each failure as
"Unexpected error occurred in scheduled task" with its full stack trace, then runs the task again 100 ms later.

Measured with LocalStack stopped for 15 s:

| Service | Stack traces | Log lines |
|---|---|---|
| `ungoliant-hunter` | 248 | 15,000 |
| `ungoliant-digester` | 167 | 11,800 |

`ungoliant-sentinel` is not affected: it waits 2 s between retries and logged 22 one-line warnings. All three services
recovered by themselves.

Options:

- Catch the failed receive in the two `consume` methods, log one line and wait before returning (a fixed 2 s, as in
  `ungoliant-sentinel`, or a growing delay). The wait must end if the thread is interrupted.
- Give the schedulers their own error handler to shorten the log entry. On its own this still retries every 100 ms, so
  it needs a delay as well.

## Open: shutdown is slow and not clean

- **`ungoliant-hunter` and `ungoliant-digester`:** idle, and given 60 s, they took 18 s and 16 s to exit. A plain
  `docker compose stop` killed both after 3 s on the test machine. The likely cause, not yet confirmed, is that Spring
  waits for running tasks, including a 20 s long poll, before it shuts the scheduler down.
- **Fetches in progress** in `ungoliant-hunter` are not interrupted. In a test they ran until they timed out, were
  reported as failures and their messages deleted, so they are not retried.
- **`ungoliant-sentinel`:** the AWS SDK's HTTP client ignores the interrupt during a long poll, so `stop()` gives up
  after 5 s and the SQS client is closed under the waiting thread. Idle, it took between 0.3 s and 5.3 s to exit.

A message that is not deleted is redelivered after its visibility timeout, so a killed service does not lose it.

Options: shorten the long polls (`wait-seconds` in `ungoliant-hunter` and `ungoliant-digester`; fixed at 20 s in
`SentinelConfig`); limit how long Spring waits at shutdown (`spring.lifecycle.timeout-per-shutdown-phase`, to be
checked); or switch to the async SQS client, so a poll in flight can be cancelled.

## Notes

Eclipse's "Organize imports" writes wildcard imports (`import java.util.*;`), which the build rejects
(`forbidWildcardImports()`) and `spotlessApply` cannot fix.
