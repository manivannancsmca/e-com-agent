package com.ecom.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.jayway.jsonpath.JsonPath;

/**
 * End-to-end tests of the User service against a real MySQL (Testcontainers), using the real Flyway
 * migrations and development seed data, real password hashing and real JWT signing/verification.
 */
@SpringBootTest(properties = {
        "USER_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "ORDER_SERVICE_CLIENT_SECRET=order-test-secret",
        "AGENT_SERVICE_CLIENT_SECRET=agent-test-secret"
})
@AutoConfigureMockMvc
@Testcontainers
class UserServiceIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    private static final String SEED_PASSWORD = "Password123!";

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtDecoder jwtDecoder;

    @Test
    void registerLoginAndReadOwnProfile() throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "New.User@Example.com", "password": "s3cret-pass", "fullName": "New User"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("new.user@example.com"))
                .andExpect(jsonPath("$.roles[0]").value("CUSTOMER"));

        String token = login("new.user@example.com", "s3cret-pass");

        mvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("New User"));
    }

    @Test
    void duplicateRegistrationIsRejected() throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "alice@example.com", "password": "another-pass", "fullName": "Imposter"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EMAIL_ALREADY_REGISTERED"));
    }

    @Test
    void invalidRegistrationReportsEveryBadField() throws Exception {
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "not-an-email", "password": "short", "fullName": ""}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.length()").value(3));
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "alice@example.com", "password": "wrong-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "nobody@example.com", "password": "wrong-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void tokenCarriesSubjectRolesIssuerAndAudienceButNoPersonalData() throws Exception {
        Jwt jwt = jwtDecoder.decode(login("alice@example.com", SEED_PASSWORD));

        assertThat(jwt.getSubject()).isEqualTo("101");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactly("CUSTOMER");
        assertThat(jwt.getAudience()).containsExactly("ecom-api");
        assertThat(jwt.getIssuer()).hasToString("http://ecom-user-service");
        assertThat(jwt.getClaims()).doesNotContainKeys("email", "name");
    }

    @Test
    void onlyAdminsCanListUsers() throws Exception {
        mvc.perform(get("/api/v1/users").header("Authorization", bearer("alice@example.com")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users").header("Authorization", bearer("admin@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").isNumber());
    }

    @Test
    void requestsWithoutTokenAreRejected() throws Exception {
        mvc.perform(get("/api/v1/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminCannotRemoveOwnAdminRole() throws Exception {
        mvc.perform(put("/api/v1/users/301/roles").header("Authorization", bearer("admin@example.com"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"roles": ["CUSTOMER"]}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CANNOT_REMOVE_OWN_ADMIN_ROLE"));
    }

    @Test
    void serviceTokenRequiresTheConfiguredSecret() throws Exception {
        String body = mvc.perform(post("/api/v1/auth/service-token").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId": "order-service", "clientSecret": "order-test-secret"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Jwt jwt = jwtDecoder.decode(JsonPath.read(body, "$.accessToken"));
        assertThat(jwt.getSubject()).isEqualTo("service:order-service");
        assertThat(jwt.getClaimAsStringList("roles")).isEqualTo(List.of("SERVICE"));

        mvc.perform(post("/api/v1/auth/service-token").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId": "order-service", "clientSecret": "guess"}
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CLIENT"));
    }

    @Test
    void jwksPublishesOnlyThePublicKey() throws Exception {
        mvc.perform(get("/api/v1/auth/.well-known/jwks.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].kid").isNotEmpty())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }

    private String bearer(String email) throws Exception {
        return "Bearer " + login(email, SEED_PASSWORD);
    }

    private String login(String email, String password) throws Exception {
        String body = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }
}
