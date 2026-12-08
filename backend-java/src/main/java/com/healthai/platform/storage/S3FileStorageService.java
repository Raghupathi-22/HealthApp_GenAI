package com.healthai.platform.storage;

import com.healthai.platform.config.AppProperties;
import com.healthai.platform.exception.FileStorageException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Stores files in Amazon S3 ({@code S3_BUCKET}). Objects inherit the bucket's default SSE-KMS encryption. Credentials come from the default
 * AWS provider chain (IRSA on EKS, env vars or profile locally). Active when {@code STORAGE_TYPE=s3}.
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "app.storage", name = "type", havingValue = "s3")
public class S3FileStorageService implements FileStorageService, DisposableBean {

    private final S3Client s3;
    private final String bucket;

    @Autowired
    public S3FileStorageService(AppProperties properties) {
        this(S3Client.builder().region(Region.of(properties.storage().awsRegion())).build(), properties.storage().s3Bucket());
    }

    S3FileStorageService(S3Client s3, String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("S3_BUCKET must be set when STORAGE_TYPE=s3");
        }
        this.s3 = s3;
        this.bucket = bucket;
        log.info("Using S3 file storage in bucket {}", bucket);
    }

    @Override
    public String store(String key, byte[] content, String contentType) {
        try {
            s3.putObject(PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(key)
                            .contentType(contentType)
                            .build(),
                    RequestBody.fromBytes(content));
            return key;
        } catch (SdkException ex) {
            throw new FileStorageException("Could not store file in S3", ex);
        }
    }

    @Override
    public byte[] load(String key) {
        try {
            return s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build()).asByteArray();
        } catch (SdkException ex) {
            throw new FileStorageException("Could not read file from S3", ex);
        }
    }

    @Override
    public void delete(String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (SdkException ex) {
            throw new FileStorageException("Could not delete file from S3", ex);
        }
    }

    @Override
    public void destroy() {
        s3.close();
    }
}
