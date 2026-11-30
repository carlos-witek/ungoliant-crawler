package org.carlos.ungoliant.hunter.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.client.builder.AwsClientBuilder;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

@Configuration(proxyBeanMethods = false)
class AwsConfig {

    @Bean(destroyMethod = "close")
    SqsClient sqsClient(final AwsProperties aws) {
        return configure(SqsClient.builder(), aws).build();
    }

    @Bean(destroyMethod = "close")
    S3Client s3Client(final AwsProperties aws) {
        // Path-style addressing (http://host/bucket/key) is what LocalStack expects.
        return configure(S3Client.builder().forcePathStyle(true), aws).build();
    }

    @Bean(destroyMethod = "close")
    DynamoDbClient dynamoDbClient(final AwsProperties aws) {
        return configure(DynamoDbClient.builder(), aws).build();
    }

    private static <B extends AwsClientBuilder<B, ?>> B configure(final B builder, final AwsProperties aws) {
        builder.region(Region.of(aws.region()));
        if (aws.endpoint() != null) {
            // LocalStack accepts any credentials; real AWS uses the default credential
            // chain.
            builder
                .endpointOverride(aws.endpoint())
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")));
        }
        return builder;
    }
}
