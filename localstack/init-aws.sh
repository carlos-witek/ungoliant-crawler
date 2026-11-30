#!/bin/sh
# Runs inside LocalStack once it is ready: creates the bucket, queues and table the services use.
set -e
awslocal s3 mb s3://ungoliant-crawler
for q in pages failed-fetches failed-parses; do
  awslocal sqs create-queue --queue-name "$q"
done
# An ungoliant-hunter worker keeps its page-links message while it waits for its host's slot and fetches the page, so
# the message must stay hidden longer than the default 30 s; it reappears after 120 s only if ungoliant-hunter stopped
# or crashed.
awslocal sqs create-queue --queue-name page-links --attributes VisibilityTimeout=120
# The crawl state shared by all ungoliant-hunter instances: one item per claimed URL, seed host and throttled host,
# and one counting the pages.
awslocal dynamodb create-table --table-name crawl-state --billing-mode PAY_PER_REQUEST \
  --attribute-definitions AttributeName=pk,AttributeType=S --key-schema AttributeName=pk,KeyType=HASH
awslocal dynamodb wait table-exists --table-name crawl-state
