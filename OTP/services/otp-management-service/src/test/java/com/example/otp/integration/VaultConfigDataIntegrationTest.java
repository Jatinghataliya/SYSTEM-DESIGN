package com.example.otp.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
@ExtendWith(OutputCaptureExtension.class)
class VaultConfigDataIntegrationTest {

    private static final String ROOT_TOKEN = "vault-test-root-token";
    private static final String MANAGEMENT_POLICY = """
            path "secret/data/local/otp-management-service" {
              capabilities = ["read"]
            }
            """;
    private static final String DELIVERY_POLICY = """
            path "secret/data/local/delivery-service" {
              capabilities = ["read"]
            }
            """;
    private static final String SECRET_MARKER = "vault-secret-must-not-be-logged";
    private static final RestTemplate REST = new RestTemplate();

    @Container
    private static final GenericContainer<?> VAULT = new GenericContainer<>(
            DockerImageName.parse("hashicorp/vault:2.2.2"))
            .withEnv("VAULT_DEV_ROOT_TOKEN_ID", ROOT_TOKEN)
            .withExposedPorts(8200)
            .withCommand("server", "-dev", "-dev-listen-address=0.0.0.0:8200",
                    "-dev-root-token-id=" + ROOT_TOKEN)
            .waitingFor(Wait.forHttp("/v1/sys/health").forPort(8200).forStatusCode(200));

    private static String vaultAddress;
    private static String managementRoleId;
    private static String managementSecretId;
    private static String deliveryRoleId;
    private static String deliverySecretId;
    private ConfigurableApplicationContext applicationContext;

    @BeforeAll
    static void configureVault() {
        vaultAddress = "http://" + VAULT.getHost() + ":" + VAULT.getMappedPort(8200);
        request(HttpMethod.POST, "sys/auth/approle", Map.of("type", "approle"), ROOT_TOKEN);
        writePolicy("otp-management-service", MANAGEMENT_POLICY);
        writePolicy("delivery-service", DELIVERY_POLICY);
        writeKvSecret("secret/data/local/otp-management-service", managementSecret());
        writeKvSecret("secret/data/local/delivery-service", Map.of(
                "DELIVERY_DB_USERNAME", "delivery-test-user",
                "DELIVERY_DB_PASSWORD", "delivery-test-password",
                "DELIVERY_FLYWAY_USERNAME", "delivery-test-migrator",
                "DELIVERY_FLYWAY_PASSWORD", "delivery-migrator-test-password",
                "OTP_LOCAL_KEK_BASE64", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "OTP_LOCAL_ENCRYPTION_KEY_ID", "vault-test-kek-v1"));
        Map<String, Object> managementRole = approleConfig("otp-management-service");
        Map<String, Object> deliveryRole = approleConfig("delivery-service");
        request(HttpMethod.POST, "auth/approle/role/otp-management-service", managementRole, ROOT_TOKEN);
        request(HttpMethod.POST, "auth/approle/role/delivery-service", deliveryRole, ROOT_TOKEN);
        String[] managementCredentials = createAppRoleCredentials("otp-management-service");
        String[] deliveryCredentials = createAppRoleCredentials("delivery-service");
        managementRoleId = managementCredentials[0];
        managementSecretId = managementCredentials[1];
        deliveryRoleId = deliveryCredentials[0];
        deliverySecretId = deliveryCredentials[1];
    }

    @BeforeEach
    void restoreManagementSecret() {
        writeKvSecret("secret/data/local/otp-management-service", managementSecret());
    }

    @AfterEach
    void closeContext() {
        if (applicationContext != null) {
            applicationContext.close();
            applicationContext = null;
        }
    }

    @Test
    void appRoleLoadsKvV2SecretsThroughSpringConfigData() {
        applicationContext = startManagementContext(
                vaultAddress, managementRoleId, managementSecretId);

        assertEquals(SECRET_MARKER,
                applicationContext.getEnvironment().getProperty("OTP_DB_PASSWORD"));
        assertEquals(SECRET_MARKER,
                applicationContext.getEnvironment().getProperty("spring.datasource.password"));
    }

    @Test
    void missingMandatorySecretDoesNotSilentlyFallBack() {
        writeKvSecret("secret/data/local/otp-management-service", Map.of(
                "OTP_DB_USERNAME", "otp-test-user",
                "OTP_FLYWAY_USERNAME", "otp-test-migrator"));
        applicationContext = startManagementContext(
                vaultAddress, managementRoleId, managementSecretId);

        assertThrows(IllegalArgumentException.class, () ->
                applicationContext.getEnvironment().getProperty("spring.datasource.password"));
    }

    @Test
    void invalidAppRoleSecretIdFailsStartupWithoutLoggingCredential() {
        String invalidSecretId = "invalid-secret-id-not-for-logs";

        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                startManagementContext(vaultAddress, managementRoleId, invalidSecretId));

        assertNotNull(failure.getMessage());
        assertFalse(failure.getMessage().contains(invalidSecretId));
    }

    @Test
    void unavailableVaultFailsStartup() {
        assertThrows(RuntimeException.class, () ->
                startManagementContext("http://127.0.0.1:1", managementRoleId, managementSecretId));
    }

    @Test
    void serviceRoleCannotReadAnotherServicesSecret() {
        String deliveryToken = login(deliveryRoleId, deliverySecretId);

        assertThrows(HttpClientErrorException.Forbidden.class, () ->
                request(HttpMethod.GET, "secret/data/local/otp-management-service", null, deliveryToken));
    }

    @Test
    void retrievedSecretIsNotWrittenToApplicationLogs(CapturedOutput output) {
        applicationContext = startManagementContext(
                vaultAddress, managementRoleId, managementSecretId);

        assertTrue(applicationContext.isActive());
        assertFalse(output.getAll().contains(SECRET_MARKER));
    }

    private ConfigurableApplicationContext startManagementContext(
            String address, String roleId, String secretId) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("spring.main.web-application-type", "none");
        properties.put("spring.autoconfigure.exclude", String.join(",",
                DataSourceAutoConfiguration.class.getName(),
                FlywayAutoConfiguration.class.getName()));
        properties.put("VAULT_URI", address);
        properties.put("VAULT_ROLE_ID", roleId);
        properties.put("VAULT_SECRET_ID", secretId);

        return new SpringApplicationBuilder(VaultTestApplication.class)
                .profiles("vault")
                .web(WebApplicationType.NONE)
                .properties(properties)
                .run();
    }

    private static Map<String, String> managementSecret() {
        return Map.of(
                "OTP_DB_USERNAME", "otp-test-user",
                "OTP_DB_PASSWORD", SECRET_MARKER,
                "OTP_FLYWAY_USERNAME", "otp-test-migrator",
                "OTP_FLYWAY_PASSWORD", "otp-test-migrator-password",
                "OTP_HMAC_KEY_ID", "vault-test-hmac-v1",
                "OTP_HMAC_KEY_BASE64", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "OTP_SCOPE_KEY_BASE64", "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
                "OTP_LOCAL_KEK_BASE64", "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=",
                "OTP_LOCAL_ENCRYPTION_KEY_ID", "vault-test-kek-v1");
    }

    private static Map<String, Object> approleConfig(String policyName) {
        return Map.of(
                "token_policies", List.of(policyName),
                "token_ttl", "30m",
                "token_max_ttl", "2h",
                "token_type", "service",
                "secret_id_ttl", "1h",
                "bind_secret_id", true);
    }

    private static String[] createAppRoleCredentials(String roleName) {
        Map<String, Object> roleIdResponse = request(
                HttpMethod.GET, "auth/approle/role/" + roleName + "/role-id", null, ROOT_TOKEN);
        Map<String, Object> secretIdResponse = request(
                HttpMethod.POST, "auth/approle/role/" + roleName + "/secret-id", Map.of(), ROOT_TOKEN);
        Map<String, Object> roleIdData = objectMap(roleIdResponse.get("data"));
        Map<String, Object> secretIdData = objectMap(secretIdResponse.get("data"));
        return new String[] {
                (String) roleIdData.get("role_id"),
                (String) secretIdData.get("secret_id")
        };
    }

    private static String login(String roleId, String secretId) {
        Map<String, Object> login = request(HttpMethod.POST, "auth/approle/login",
                Map.of("role_id", roleId, "secret_id", secretId), null);
        return (String) objectMap(login.get("auth")).get("client_token");
    }

    private static void writePolicy(String name, String policy) {
        request(HttpMethod.PUT, "sys/policies/acl/" + name, Map.of("policy", policy), ROOT_TOKEN);
    }

    private static void writeKvSecret(String path, Map<String, String> secret) {
        request(HttpMethod.POST, path, Map.of("data", secret), ROOT_TOKEN);
    }

    private static Map<String, Object> request(
            HttpMethod method, String path, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.set("X-Vault-Token", token);
        }
        HttpEntity<Object> request = new HttpEntity<>(body, headers);
        ResponseEntity<Map<String, Object>> response = REST.exchange(
                vaultAddress + "/v1/" + path,
                method,
                request,
                new org.springframework.core.ParameterizedTypeReference<>() {
                });
        return response.getBody() == null ? Map.of() : response.getBody();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> objectMap(Object value) {
        return (Map<String, Object>) value;
    }

    @Configuration
    @EnableAutoConfiguration
    static class VaultTestApplication {
    }
}
