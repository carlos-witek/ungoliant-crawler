#!/bin/sh
# Runs inside LocalStack once it is ready: creates the bucket and queues the services use.
set -e
awslocal s3 mb s3://ungoliant-crawler
for q in pages failed-fetches failed-parses; do
  awslocal sqs create-queue --queue-name "$q"
done
# An ungoliant-hunter worker keeps its page-links message while it waits for its host's slot and fetches the page, so
# the message must stay hidden longer than the default 30 s; it reappears after 120 s only if ungoliant-hunter stopped
# or crashed.
awslocal sqs create-queue --queue-name page-links --attributes VisibilityTimeout=120
