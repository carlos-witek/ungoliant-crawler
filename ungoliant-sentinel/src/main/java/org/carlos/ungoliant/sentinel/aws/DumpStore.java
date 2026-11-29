package org.carlos.ungoliant.sentinel.aws;

import org.carlos.ungoliant.sentinel.config.AwsProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Reads the error dumps that ungoliant-hunter and ungoliant-digester store in
 * S3 when a fetch or parse fails.
 */
@Component
public class DumpStore {

    private final S3Client s3;
    private final String bucket;

    DumpStore(final S3Client s3, final AwsProperties aws) {
        this.s3 = s3;
        this.bucket = aws.bucket();
    }

    public byte[] get(final String key) {
        return s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)).asByteArray();
    }
}
