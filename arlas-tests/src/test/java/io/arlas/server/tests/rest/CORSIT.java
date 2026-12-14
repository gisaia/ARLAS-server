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

package io.arlas.server.tests.rest;

import io.arlas.commons.config.ArlasConfiguration;
import io.arlas.commons.config.ArlasCorsConfiguration;
import io.arlas.commons.exceptions.ArlasConfigurationException;
import io.arlas.commons.rest.utils.CORSUtil;
import io.arlas.server.tests.AbstractTestContext;
import io.dropwizard.core.setup.Environment;
import io.federecio.dropwizard.swagger.SwaggerBundleConfiguration;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.handler.CrossOriginHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static io.restassured.RestAssured.given;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.*;

public class CORSIT extends AbstractTestContext {
    public static final String ACCESS_CONTROL_ALLOW_ORIGIN_HEADER = "Access-Control-Allow-Origin";
    public static final String ACCESS_CONTROL_EXPOSE_HEADERS_HEADER = "Access-Control-Expose-Headers";
    public static final String ACCESS_CONTROL_ALLOW_CREDENTIALS_HEADER = "Access-Control-Allow-Credentials";

    private static ArlasCorsConfiguration corsConfig(Boolean enabled, String allowedOrigins, boolean allowedCredentials) {
        ArlasCorsConfiguration cfg = new ArlasCorsConfiguration();
        cfg.enabled = enabled;
        cfg.allowedOrigins = allowedOrigins;
        cfg.allowedHeaders = "Content-Type,Authorization";
        cfg.allowedMethods = "OPTIONS,GET,POST";
        cfg.allowedCredentials = allowedCredentials;
        cfg.exposedHeaders = "Content-Type,Location";
        return cfg;
    }

    @Test
    public void testCORS() throws Exception {

        // CHECK CORS
        String exposeHeaders = given()
                .header("Origin", "http://example.com")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "X-Requested-With")
                .when().get(arlasPath + "collections/")
                .then()
                .header(ACCESS_CONTROL_ALLOW_ORIGIN_HEADER, "http://example.com")
                .header(ACCESS_CONTROL_ALLOW_CREDENTIALS_HEADER, "true")
                .extract().header(ACCESS_CONTROL_EXPOSE_HEADERS_HEADER);

        assertThat(Arrays.asList(exposeHeaders.split(",")),
                containsInAnyOrder("Content-Type", "Authorization", "X-Requested-With",
                        "Content-Length", "Accept", "Origin", "Location", "WWW-Authenticate"));
    }

    @Test
    public void rejectsWildcardOriginWithCredentials() {
        ArlasCorsConfiguration cfg = corsConfig(true, "*", true);
        assertThrows(ArlasConfigurationException.class, cfg::check);

        ArlasConfiguration arlasCfg = new ArlasConfiguration();
        arlasCfg.swaggerBundleConfiguration = new SwaggerBundleConfiguration();
        arlasCfg.arlasCorsConfiguration = cfg;
        assertThrows(ArlasConfigurationException.class, arlasCfg::check);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            " * ",
            "https://example.com,*",
            "https://example.com, * ",
            "   ",
            ","
    })
    public void rejectsWildcardAndBlankOriginsWithCredentials(String origins) {
        ArlasCorsConfiguration cfg = corsConfig(true, origins, true);
        assertThrows(ArlasConfigurationException.class, cfg::check,
                "Expected rejection for allowed_origins='" + origins + "' with allowed_credentials=true");
    }

    @Test
    public void rejectsNullOriginsWithCredentials() {
        ArlasCorsConfiguration cfg = corsConfig(true, null, true);
        assertThrows(ArlasConfigurationException.class, cfg::check);
    }

    @Test
    public void allowsExplicitOriginsWithCredentials() throws Exception {
        ArlasCorsConfiguration cfg = corsConfig(true, "http://example.com, https://app.example.com", true);
        assertDoesNotThrow(cfg::check);

        Environment env = new Environment("cors-test");
        CORSUtil.configureCors(env, cfg);

        Handler handler = env.getApplicationContext().getHandler();
        assertInstanceOf(CrossOriginHandler.class, handler);
        CrossOriginHandler corsHandler = (CrossOriginHandler) handler;
        assertTrue(corsHandler.isAllowCredentials());
        assertTrue(corsHandler.getAllowedOriginPatterns().contains("http://example.com"));
        assertTrue(corsHandler.getAllowedOriginPatterns().contains("https://app.example.com"));
    }

    @Test
    public void allowsScopedSubdomainRegexWithCredentials() {
        ArlasCorsConfiguration cfg = corsConfig(true, "https://.*\\.example\\.com", true);
        assertDoesNotThrow(cfg::check);
    }

    @Test
    public void allowsWildcardOriginWithoutCredentials() throws Exception {
        ArlasCorsConfiguration cfg = corsConfig(true, "*", false);
        assertDoesNotThrow(cfg::check);

        Environment env = new Environment("cors-test");
        CORSUtil.configureCors(env, cfg);

        Handler handler = env.getApplicationContext().getHandler();
        assertInstanceOf(CrossOriginHandler.class, handler);
        CrossOriginHandler corsHandler = (CrossOriginHandler) handler;
        assertFalse(corsHandler.isAllowCredentials());
        assertTrue(corsHandler.getAllowedOriginPatterns().contains("*"));
    }

    @Test
    public void allowsWildcardWithCredentialsWhenCorsDisabled() {
        ArlasCorsConfiguration cfg = corsConfig(false, "*", true);
        assertDoesNotThrow(cfg::check);
    }

    @Override
    protected String getUrlPath(String collection) {
        return null;
    }
}
