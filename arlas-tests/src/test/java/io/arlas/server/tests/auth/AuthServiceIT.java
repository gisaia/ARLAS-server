/*
 * Licensed to Gisaïa under one or more contributor
 * license agreements. See the NOTICE.txt file distributed with
 * this work for additional information regarding copyright
 * ownership. Gisaïa licenses this file to you under
 * the Apache License, Version 2.0 (the "License"); you may
 * not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package io.arlas.server.tests.auth;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.sun.net.httpserver.HttpServer;
import io.arlas.server.tests.AbstractTestContext;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static io.restassured.RestAssured.when;

public class AuthServiceIT extends AbstractTestContext {

    private static final String ACCESS_TOKEN = JWT.create()
            .withSubject("auth0|5d3edf94bb48b40ec7016f4a")
            .withClaim("email", "tech@gisaia.com")
            .withExpiresAt(Instant.now().plusSeconds(3600))
            .sign(Algorithm.HMAC256("test-secret"));

    private static final String INVALID_ACCESS_TOKEN = JWT.create()
            .withSubject("invalid-user")
            .withExpiresAt(Instant.now().plusSeconds(3600))
            .sign(Algorithm.HMAC256("wrong-secret"));

    private static final String RPT_TOKEN = JWT.create()
            .withSubject("auth0|5d3edf94bb48b40ec7016f4a")
            .withClaim("email", "tech@gisaia.com")
            .withClaim("http://arlas.io/permissions", List.of(
                    "rule:collections:GET:100",
                    "rule:explore/_list:GET:200",
                    "variable:organisation:gisaia",
                    "header:Partition-Filter:${organisation}",
                    "rule:explore/${organisation}/_search:GET:300"
            ))
            .withClaim("http://arlas.io/roles", Map.of("gisaia", List.of("role:gisaiaExplorer")))
            .withExpiresAt(Instant.now().plusSeconds(3600))
            .sign(Algorithm.HMAC256("test-secret"));

    private static final String AUTH_HEADER = "Bearer " + ACCESS_TOKEN;
    private static final String INVALID_AUTH_HEADER = "Bearer " + INVALID_ACCESS_TOKEN;

    private static HttpServer mockAuthServer;

    @BeforeAll
    public static void startMockAuthServer() throws IOException {
        int port = Integer.parseInt(Optional.ofNullable(System.getenv("ARLAS_AUTH_MOCK_PORT")).orElse("9990"));
        mockAuthServer = HttpServer.create(new InetSocketAddress(port), 0);
        mockAuthServer.createContext("/permissions", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
            if (auth != null && auth.equalsIgnoreCase("bearer " + ACCESS_TOKEN)) {
                byte[] body = RPT_TOKEN.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON);
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            } else {
                exchange.sendResponseHeaders(401, -1);
            }
            exchange.close();
        });
        mockAuthServer.start();
    }

    @AfterAll
    public static void stopMockAuthServer() {
        if (mockAuthServer != null) {
            mockAuthServer.stop(0);
        }
    }

    @Test
    public void testAccessPublicResourceWithoutAuthHeader() throws Exception {
        when().get(arlasPath + "swagger")
                .then().statusCode(200);
    }

    @Test
    public void testAccessPublicResourceWithInvalidAuthHeader() throws Exception {
        given().header(HttpHeaders.AUTHORIZATION, "foo")
                .when().get(arlasPath + "swagger")
                .then().statusCode(200);
    }

    @Test
    public void testAccessPublicResourceWithValidAuthHeader() throws Exception {
        given().header(HttpHeaders.AUTHORIZATION, AUTH_HEADER)
                .when().get(arlasPath + "swagger")
                .then().statusCode(200);
    }

    @Test
    public void testAccessProtectedResourceWithoutAuthHeader() throws Exception {
        when().get(getUrlPath(""))
                .then().statusCode(401);
    }

    @Test
    public void testAccessProtectedResourceWithInvalidAuthHeader() throws Exception {
        given().header(HttpHeaders.AUTHORIZATION, "foo")
                .when().get(getUrlPath(""))
                .then().statusCode(401);
    }

    @Test
    public void testAccessProtectedResourceWithInvalidBearerToken() throws Exception {
        given().header(HttpHeaders.AUTHORIZATION, INVALID_AUTH_HEADER)
                .when().get(getUrlPath(""))
                .then().statusCode(401);
    }

    @Test
    public void testAccessProtectedResourceWithValidAuthHeader() throws Exception {
        given().header(HttpHeaders.AUTHORIZATION, AUTH_HEADER)
                .when().get(getUrlPath(""))
                .then().statusCode(200);
    }

    @Test
    public void testAccessForbiddenResourceWithValidAuthHeader() throws Exception {
        given().header(HttpHeaders.AUTHORIZATION, AUTH_HEADER)
                .when().get(getUrlPath("/_export"))
                .then().statusCode(403);
    }

    @Override
    protected String getUrlPath(String p) {
        return arlasPath + "collections" + p;
    }
}
