package com.kningc.serverlink.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class ConfigValidatorTest {
    private static final String CONFIG_SECRET =
        Base64.getEncoder().encodeToString(new byte[32]);
    private static final String ENVIRONMENT_SECRET =
        Base64.getEncoder().encodeToString(new byte[48]);

    @Test
    void usesTomlSecretWhenEnvironmentVariableIsAbsent() {
        assertArrayEquals(
            Base64.getDecoder().decode(CONFIG_SECRET),
            ConfigValidator.resolveSecret(
                CONFIG_SECRET,
                "UNIMX_SERVERLINK_HMAC_SECRET",
                Map.of(),
                true
            )
        );
    }

    @Test
    void environmentVariableOverridesTomlSecret() {
        assertArrayEquals(
            Base64.getDecoder().decode(ENVIRONMENT_SECRET),
            ConfigValidator.resolveSecret(
                CONFIG_SECRET,
                "UNIMX_SERVERLINK_HMAC_SECRET",
                Map.of("UNIMX_SERVERLINK_HMAC_SECRET", ENVIRONMENT_SECRET),
                true
            )
        );
    }

    @Test
    void disabledIntegrationsDoNotRequireASecret() {
        assertEquals(
            0,
            ConfigValidator.resolveSecret("", "", Map.of(), false).length
        );
    }

    @Test
    void enabledIntegrationRequiresASecret() {
        assertThrows(
            IllegalStateException.class,
            () -> ConfigValidator.resolveSecret("", "", Map.of(), true)
        );
    }

    @Test
    void rejectsShortSecrets() {
        String shortSecret = Base64.getEncoder().encodeToString(new byte[31]);
        assertThrows(
            IllegalStateException.class,
            () -> ConfigValidator.resolveSecret(shortSecret, "", Map.of(), true)
        );
    }
}
