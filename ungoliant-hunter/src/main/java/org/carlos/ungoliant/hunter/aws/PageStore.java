package org.carlos.ungoliant.hunter.aws;

import org.carlos.ungoliant.hunter.config.AwsProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Writes objects to the service's S3 bucket: the markup of fetched pages, and
 * the error dumps ungoliant-hunter writes when a fetch fails.
 */
@Component
public class PageStore {

    private final S3Client s3;
    private final String bucket;

    PageStore(final S3Client s3, final AwsProperties aws) {
        this.s3 = s3;
        this.bucket = aws.bucket();
    }

    public void put(final String key, final String contentType, final byte[] content) {
        s3.putObject(r -> r.bucket(bucket).key(key).contentType(contentType), RequestBody.fromBytes(content));
    }
}
