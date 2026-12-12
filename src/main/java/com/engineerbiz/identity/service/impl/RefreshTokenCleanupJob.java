package com.engineerbiz.identity.service.impl;

import com.engineerbiz.identity.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Scheduled maintenance job pruning expired and long-revoked refresh tokens
 * to prevent unbounded growth of the refresh_tokens table.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RefreshTokenCleanupJob {

    private final RefreshTokenRepository refreshTokenRepository;

    @Scheduled(cron = "${app.security.jwt.cleanup-cron:0 0 3 * * *}")
    @Transactional
    public void purgeStaleRefreshTokens() {
        Instant cutoff = Instant.now().minus(30, ChronoUnit.DAYS);
        int deleted = refreshTokenRepository.deleteExpiredOrRevokedBefore(cutoff);
        if (deleted > 0) {
            log.info("Purged {} stale refresh token records older than {}", deleted, cutoff);
        }
    }
}
