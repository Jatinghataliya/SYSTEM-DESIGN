package com.example.otp;

import com.example.otp.services.CreateChallengeCommand;
import com.example.otp.services.CreateChallengeResult;
import com.example.otp.services.CreateChallengeService;
import com.example.otp.services.VerificationResult;
import com.example.otp.services.VerifyChallengeService;
import com.example.otp.domain.VerificationStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:otp;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.flyway.username=test",
        "spring.flyway.password=test",
        "otp.jwt.issuer-uri=https://issuer.test",
        "otp.jwt.jwk-set-uri=https://issuer.test/jwks",
        "otp.jwt.audience=otp-management",
        "otp.security.hmac-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "otp.security.scope-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "otp.security.local-kek-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class OtpManagementApplicationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CreateChallengeService createChallengeService;

    @MockitoBean
    private VerifyChallengeService verifyChallengeService;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.when(createChallengeService.create(
                        org.mockito.ArgumentMatchers.any(CreateChallengeCommand.class)))
                .thenReturn(new CreateChallengeResult(
                        java.util.UUID.fromString("8b6a48ee-f46c-42ea-8688-251639435113"),
                        java.time.Instant.parse("2026-12-19T12:05:00Z")));
        org.mockito.Mockito.when(verifyChallengeService.verify(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new VerificationResult(VerificationStatus.INVALID_CODE, 4));
    }

    @Test
    void createEndpointUsesTenantFromAuthenticatedJwt() throws Exception {
        java.util.UUID tenantId = java.util.UUID.fromString("c879a5ac-42a4-4d55-a2aa-9e570d61f29d");
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges")
                        .with(jwtForTenant(tenantId, true))
                        .header("Idempotency-Key", "req-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "tenantId": "00000000-0000-0000-0000-000000000000",
                                  "userReference": "user-456",
                                  "purpose": "LOGIN",
                                  "channel": "SMS",
                                  "destination": "+14155550123"
                                }
                                """))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.challengeId").value("8b6a48ee-f46c-42ea-8688-251639435113"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.otp").doesNotExist());

        org.mockito.ArgumentCaptor<CreateChallengeCommand> command =
                org.mockito.ArgumentCaptor.forClass(CreateChallengeCommand.class);
        org.mockito.Mockito.verify(createChallengeService).create(command.capture());
        org.junit.jupiter.api.Assertions.assertEquals(tenantId, command.getValue().tenantId());
    }

    @Test
    void createEndpointRequiresOtpCreateScope() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges")
                        .with(jwtForTenant(java.util.UUID.randomUUID(), false)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isForbidden());
    }

    @Test
    void createEndpointRequiresAuthentication() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isUnauthorized());
    }

    @Test
    void createEndpointRejectsInvalidRequestBeforeCallingService() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges")
                        .with(jwtForTenant(java.util.UUID.randomUUID(), true))
                        .header("Idempotency-Key", "req-123")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isBadRequest());

        org.mockito.Mockito.verifyNoInteractions(createChallengeService);
    }

    @Test
    void verifyEndpointRequiresVerifyScopeAndUsesTenantFromJwt() throws Exception {
        java.util.UUID tenantId = java.util.UUID.fromString("c879a5ac-42a4-4d55-a2aa-9e570d61f29d");
        java.util.UUID challengeId = java.util.UUID.randomUUID();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges/{challengeId}/verify", challengeId)
                        .with(jwtForTenant(tenantId, false))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"123456"}
                                """))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.status").value("INVALID_CODE"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.verified").value(false));

        org.mockito.Mockito.verify(verifyChallengeService).verify(tenantId, challengeId, "123456");
    }

    @Test
    void verifyEndpointRejectsCreateOnlyScope() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges/{challengeId}/verify", java.util.UUID.randomUUID())
                        .with(jwtForTenant(java.util.UUID.randomUUID(), true))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"123456"}
                                """))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isForbidden());
        org.mockito.Mockito.verifyNoInteractions(verifyChallengeService);
    }

    @Test
    void verifyEndpointRejectsMalformedOtpBeforeCallingService() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/challenges/{challengeId}/verify", java.util.UUID.randomUUID())
                        .with(jwtForTenant(java.util.UUID.randomUUID(), false))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"12345"}
                                """))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .status().isBadRequest());
        org.mockito.Mockito.verifyNoInteractions(verifyChallengeService);
    }

    private static RequestPostProcessor jwtForTenant(java.util.UUID tenantId, boolean hasCreateScope) {
        var jwtRequest = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .jwt()
                .jwt(jwt -> jwt.claim("tenant_id", tenantId.toString()));
        if (hasCreateScope) {
            jwtRequest.authorities(new SimpleGrantedAuthority("SCOPE_otp.create"));
        } else {
            jwtRequest.authorities(new SimpleGrantedAuthority("SCOPE_otp.verify"));
        }
        return jwtRequest;
    }
}
