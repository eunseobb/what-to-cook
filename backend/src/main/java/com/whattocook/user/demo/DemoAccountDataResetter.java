package com.whattocook.user.demo;

import com.whattocook.ai.service.AiRateLimiter;
import com.whattocook.global.config.StorageProperties;
import com.whattocook.recipe.service.RecipeCache;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;

@Component
@Profile("demo")
@RequiredArgsConstructor
class DemoAccountDataResetter implements DemoAccountResetter {

    private final JdbcClient jdbc;
    private final S3Client storage;
    private final StorageProperties storageProperties;
    private final AiRateLimiter aiRateLimiter;
    private final RecipeCache recipeCache;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reset(long userId) {
        deleteCommunityData(userId);
        execute("DELETE FROM user_preference_tag WHERE user_id = :userId", userId);
        execute("DELETE FROM user_excluded_ingredient WHERE user_id = :userId", userId);
        execute("DELETE FROM user_behavior_tag_weight WHERE user_id = :userId", userId);
        execute("DELETE FROM demo_upload_ticket WHERE user_id = :userId", userId);

        // The session is already revoked; ticket uploads and reset take the same slot lock.
        // A storage failure leaves the database changes and pool transition uncommitted.
        String bucket = storageProperties.bucket();
        String prefix = "recipes/%d/".formatted(userId);
        var request = ListObjectsV2Request.builder().bucket(bucket).prefix(prefix).build();
        for (var page : storage.listObjectsV2Paginator(request)) {
            for (var object : page.contents()) {
                if (!object.key().startsWith(prefix)) {
                    throw new IllegalStateException("Unexpected object outside reset prefix");
                }
                storage.deleteObject(delete -> delete.bucket(bucket).key(object.key()));
            }
        }
        aiRateLimiter.clear(userId);
    }

    private void deleteCommunityData(long userId) {
        // Block concurrent writes targeting an owned recipe or parent comment before collecting its dependencies.
        List<Long> ownedRecipeIds = jdbc.sql("SELECT id FROM recipe WHERE author_id = :userId ORDER BY id FOR UPDATE")
                .param("userId", userId).query(Long.class).list();
        // Deleted recipes must not stay readable from the detail cache; eviction runs after commit.
        recipeCache.evictDetail(ownedRecipeIds);
        jdbc.sql("""
                SELECT id FROM comment WHERE user_id = :userId
                    OR recipe_id IN (SELECT id FROM recipe WHERE author_id = :userId)
                ORDER BY id FOR UPDATE
                """).param("userId", userId).query(Long.class).list();

        execute("""
                DELETE FROM report
                WHERE reporter_id = :userId
                    OR (target_type = 'RECIPE' AND target_id IN (SELECT id FROM recipe WHERE author_id = :userId))
                    OR (target_type = 'COMMENT' AND target_id IN (
                        SELECT id FROM comment WHERE user_id = :userId
                            OR recipe_id IN (SELECT id FROM recipe WHERE author_id = :userId)))
                """, userId);

        // Keep other users' contributions on surviving recipes, even if their parent is removed.
        execute("""
                UPDATE comment AS reply SET parent_id = NULL
                FROM comment AS parent
                WHERE reply.parent_id = parent.id AND parent.user_id = :userId
                    AND reply.user_id <> :userId
                    AND NOT EXISTS (SELECT 1 FROM recipe WHERE id = reply.recipe_id AND author_id = :userId)
                """, userId);
        execute("""
                DELETE FROM comment WHERE user_id = :userId
                    OR recipe_id IN (SELECT id FROM recipe WHERE author_id = :userId)
                """, userId);
        execute("""
                DELETE FROM recipe_bookmark WHERE user_id = :userId
                    OR recipe_id IN (SELECT id FROM recipe WHERE author_id = :userId)
                """, userId);
        execute("""
                WITH removed AS (
                    DELETE FROM recipe_like WHERE user_id = :userId
                        OR recipe_id IN (SELECT id FROM recipe WHERE author_id = :userId)
                    RETURNING recipe_id
                ), counts AS (
                    SELECT recipe_id, count(*)::integer AS removed_count FROM removed GROUP BY recipe_id
                )
                UPDATE recipe SET like_count = greatest(0, like_count - counts.removed_count)
                FROM counts WHERE recipe.id = counts.recipe_id
                """, userId);
        // Ingredients, steps, and tags attached to deleted recipes cascade through their FKs.
        execute("DELETE FROM recipe WHERE author_id = :userId", userId);
    }

    private void execute(String sql, long userId) {
        jdbc.sql(sql).param("userId", userId).update();
    }
}
