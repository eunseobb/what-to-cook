package com.whattocook.user.demo;

import com.whattocook.global.config.StorageProperties;
import com.whattocook.global.error.BusinessException;
import com.whattocook.global.error.ErrorCode;
import com.whattocook.global.security.DemoSessionIdentity;
import com.whattocook.recipe.dto.PresignedUrlResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

@Service
@Profile("demo")
@RequiredArgsConstructor
public class DemoImageUploadService {

    private final JdbcClient jdbc;
    private final DemoSessionService sessions;
    private final S3Client storage;
    private final StorageProperties properties;

    public PresignedUrlResponse issue(long userId, String objectKey, String contentType, long size) {
        UUID sessionId = DemoSessionIdentity.current();
        if (sessionId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        UUID ticketId = UUID.randomUUID();
        Instant expiresAt = Instant.now().plus(properties.presignExpiry());
        jdbc.sql("""
                INSERT INTO demo_upload_ticket (id, user_id, session_id, object_key, content_type, size_bytes, expires_at)
                VALUES (:id, :userId, :sessionId, :objectKey, :contentType, :size, :expiresAt)
                """).param("id", ticketId).param("userId", userId).param("sessionId", sessionId)
                .param("objectKey", objectKey).param("contentType", contentType).param("size", size)
                .param("expiresAt", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC)).update();
        return new PresignedUrlResponse("/api/uploads/demo/" + ticketId,
                properties.publicBaseUrl() + "/" + objectKey, expiresAt);
    }

    void upload(UUID ticketId, HttpServletRequest request) {
        try {
            Ticket ticket = jdbc.sql("""
                    SELECT user_id, session_id, object_key, content_type, size_bytes FROM demo_upload_ticket
                    WHERE id = :id AND expires_at > CURRENT_TIMESTAMP
                    """).param("id", ticketId).query((rs, row) -> new Ticket(rs.getLong("user_id"),
                            rs.getObject("session_id", UUID.class), rs.getString("object_key"),
                            rs.getString("content_type"), rs.getLong("size_bytes")))
                    .optional().orElseThrow(DemoImageUploadService::invalidTicket);

            byte[] body = readBody(request, ticket);
            boolean uploaded = sessions.withActiveSession(ticket.userId(), ticket.sessionId(), true, () -> {
                // Recheck the one-time ticket and expiry after acquiring the account lock.
                int consumed = jdbc.sql("""
                        DELETE FROM demo_upload_ticket WHERE id = :id AND expires_at > clock_timestamp()
                        """).param("id", ticketId).update();
                if (consumed != 1) {
                    throw invalidTicket();
                }
                storage.putObject(put -> put.bucket(properties.bucket()).key(ticket.objectKey())
                        .contentType(ticket.contentType()).contentLength(ticket.size()), RequestBody.fromBytes(body));
            });
            if (!uploaded) {
                throw invalidTicket();
            }
        } catch (DataAccessException | SdkException e) {
            throw new BusinessException(ErrorCode.DEMO_LOGIN_UNAVAILABLE);
        }
    }

    private byte[] readBody(HttpServletRequest request, Ticket ticket) {
        if (request.getContentLengthLong() != ticket.size() || ticket.size() > properties.maxFileSize().toBytes()
                || !ticket.contentType().equalsIgnoreCase(request.getContentType())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
        try {
            byte[] body = request.getInputStream().readNBytes(Math.toIntExact(ticket.size()));
            if (body.length != ticket.size()) {
                throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
            }
            return body;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    private static BusinessException invalidTicket() {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
    }

    private record Ticket(long userId, UUID sessionId, String objectKey, String contentType, long size) {
    }
}
