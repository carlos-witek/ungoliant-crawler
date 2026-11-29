package org.carlos.ungoliant.digester.aws;

import org.carlos.ungoliant.digester.config.AwsProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Reads and writes objects in the service's S3 bucket: page markup stored by
 * ungoliant-hunter, and the error dumps ungoliant-digester writes when a page
 * fails.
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

    public byte[] get(final String key) {
        return s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)).asByteArray();
    }
}
