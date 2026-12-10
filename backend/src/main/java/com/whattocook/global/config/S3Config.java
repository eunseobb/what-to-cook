package com.whattocook.global.config;

import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
public class S3Config {

    @Bean(destroyMethod = "close")
    public S3Presigner s3Presigner(StorageProperties properties) {
        S3Presigner.Builder builder = S3Presigner.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials(properties));
        if (StringUtils.hasText(properties.endpoint())) {
            builder.endpointOverride(URI.create(properties.endpoint())).serviceConfiguration(pathStyle());
        }
        return builder.build();
    }

    /** 서버가 직접 객체를 확인할 때 쓴다(시드 썸네일 존재 확인). */
    @Bean(destroyMethod = "close")
    public S3Client s3Client(StorageProperties properties, Environment environment) {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials(properties));
        if (StringUtils.hasText(properties.endpoint())) {
            S3Configuration configuration = pathStyle();
            if (environment.matchesProfiles("demo")) {
                // SeaweedFS 3.80 stores an aws-chunked body as-is. Send the file bytes directly.
                configuration = configuration.toBuilder().chunkedEncodingEnabled(false).build();
                builder.requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED);
            }
            builder.endpointOverride(URI.create(properties.endpoint())).serviceConfiguration(configuration);
        }
        return builder.build();
    }

    private static AwsCredentialsProvider credentials(StorageProperties properties) {
        return StringUtils.hasText(properties.accessKey())
                ? StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey()))
                : DefaultCredentialsProvider.builder().build();
    }

    // MinIO 등 S3 호환 스토리지는 경로 방식(endpoint/bucket/key) 주소를 쓴다.
    private static S3Configuration pathStyle() {
        return S3Configuration.builder().pathStyleAccessEnabled(true).build();
    }
}
