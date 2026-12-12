package com.engineerbiz.identity.service.impl;

import com.engineerbiz.identity.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Isolates emergency token revocation in an independent REQUIRES_NEW transaction
 * so compromise-detection revocations are committed even when the caller throws
 * an authentication exception and rolls back its outer transaction.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenRevocationService {

    private final RefreshTokenRepository refreshTokenRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeAllUserTokensImmediately(UUID userId) {
        refreshTokenRepository.revokeAllUserTokens(userId, Instant.now());
        log.warn("Committed immediate revocation of all refresh tokens for user [{}]", userId);
    }
}