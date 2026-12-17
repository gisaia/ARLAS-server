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

package io.arlas.server.tests.utils;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.arlas.commons.exceptions.ArlasConfigurationException;
import io.arlas.commons.exceptions.InternalServerErrorException;
import io.arlas.server.core.app.ElasticConfiguration;
import io.arlas.server.core.impl.elastic.utils.ElasticClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class ElasticClientTlsTest {

    private static HttpsServer httpsServer;
    private static HttpServer httpServer;
    private static final AtomicReference<String> lastAuthHeader = new AtomicReference<>();

    @BeforeAll
    static void startStubServers(@TempDir Path tempDir) throws Exception {
        Path keystorePath = tempDir.resolve("localhost.p12");
        char[] password = "changeit".toCharArray();

        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process proc = new ProcessBuilder(
                keytool, "-genkeypair",
                "-alias", "localhost",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-storetype", "PKCS12",
                "-keystore", keystorePath.toString(),
                "-storepass", new String(password),
                "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost,ip:127.0.0.1",
                "-validity", "1"
        ).redirectErrorStream(true).start();
        String keytoolOutput = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = proc.waitFor();
        assertEquals(0, exit, "keytool failed to generate self-signed test certificate: " + keytoolOutput);

        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream is = Files.newInputStream(keystorePath)) {
            keyStore.load(is, password);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, password);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(kmf.getKeyManagers(), null, null);

        httpsServer = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpsServer.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        httpsServer.createContext("/test", ElasticClientTlsTest::handleIndexExists);
        httpsServer.start();

        httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/test", ElasticClientTlsTest::handleIndexExists);
        httpServer.start();
    }

    @AfterAll
    static void stopStubServers() {
        if (httpsServer != null) {
            httpsServer.stop(0);
        }
        if (httpServer != null) {
            httpServer.stop(0);
        }
    }

    private static void handleIndexExists(HttpExchange exchange) throws IOException {
        lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
        exchange.getResponseHeaders().set("X-Elastic-Product", "Elasticsearch");
        exchange.sendResponseHeaders(200, -1);
        exchange.close();
    }

    private ElasticConfiguration baseHttpsConfig() {
        ElasticConfiguration conf = new ElasticConfiguration();
        conf.elasticnodes = "127.0.0.1:" + httpsServer.getAddress().getPort();
        conf.elasticEnableSsl = true;
        conf.elasticSocketTimeout = 5000;
        return conf;
    }

    @Test
    void defaultConfigurationDisablesIgnoreCertsAndNormalizesNull() throws ArlasConfigurationException {
        ElasticConfiguration conf = new ElasticConfiguration();
        assertEquals(Boolean.FALSE, conf.elasticIgnoreCerts);

        conf.elasticnodes = "localhost:9200";
        conf.elasticEnableSsl = true;
        conf.elasticIgnoreCerts = null;
        conf.check();
        assertEquals(Boolean.FALSE, conf.elasticIgnoreCerts);
    }

    @Test
    void defaultRejectsSelfSignedCertificateWhenSslEnabled() throws Exception {
        ElasticConfiguration conf = baseHttpsConfig();
        assertFalse(conf.elasticIgnoreCerts);
        ElasticClient elasticClient = new ElasticClient(conf);
        try {
            InternalServerErrorException ex = assertThrows(
                    InternalServerErrorException.class,
                    () -> elasticClient.indexExists("test")
            );
            assertTrue(
                    ex.getMessage() != null && (ex.getMessage().contains("PKIX") || ex.getMessage().contains("certificate")),
                    "Expected TLS certificate validation failure, got: " + ex.getMessage()
            );
        } finally {
            elasticClient.getClient()._transport().close();
        }
    }

    @Test
    void nullIgnoreCertsFailsClosedWithoutNpe() throws Exception {
        ElasticConfiguration conf = baseHttpsConfig();
        conf.elasticIgnoreCerts = null;
        ElasticClient elasticClient = new ElasticClient(conf);
        try {
            InternalServerErrorException ex = assertThrows(
                    InternalServerErrorException.class,
                    () -> elasticClient.indexExists("test")
            );
            assertTrue(
                    ex.getMessage() != null && (ex.getMessage().contains("PKIX") || ex.getMessage().contains("certificate")),
                    "Expected TLS certificate validation failure, got: " + ex.getMessage()
            );
        } finally {
            elasticClient.getClient()._transport().close();
        }
    }

    @Test
    void authenticatedClientRejectsSelfSignedCertificateByDefault() throws Exception {
        lastAuthHeader.set(null);
        ElasticConfiguration conf = baseHttpsConfig();
        conf.elasticCredentials = "elastic:secret";
        ElasticClient elasticClient = new ElasticClient(conf);
        try {
            InternalServerErrorException ex = assertThrows(
                    InternalServerErrorException.class,
                    () -> elasticClient.indexExists("test")
            );
            assertTrue(
                    ex.getMessage() != null && (ex.getMessage().contains("PKIX") || ex.getMessage().contains("certificate")),
                    "Expected TLS certificate validation failure, got: " + ex.getMessage()
            );
            assertNull(lastAuthHeader.get(), "Credentials must not be transmitted to an untrusted TLS server");
        } finally {
            elasticClient.getClient()._transport().close();
        }
    }

    @Test
    void explicitIgnoreCertsOptInAllowsSelfSignedCertWithAndWithoutCredentials() throws Exception {
        lastAuthHeader.set(null);
        ElasticConfiguration unauthConf = baseHttpsConfig();
        unauthConf.elasticIgnoreCerts = true;
        ElasticClient unauthClient = new ElasticClient(unauthConf);
        try {
            assertTrue(unauthClient.indexExists("test"));
        } finally {
            unauthClient.getClient()._transport().close();
        }

        lastAuthHeader.set(null);
        ElasticConfiguration authConf = baseHttpsConfig();
        authConf.elasticIgnoreCerts = true;
        authConf.elasticCredentials = "elastic:secret";
        ElasticClient authClient = new ElasticClient(authConf);
        try {
            assertTrue(authClient.indexExists("test"));
            String expectedAuth = "Basic " + Base64.getEncoder()
                    .encodeToString("elastic:secret".getBytes(StandardCharsets.UTF_8));
            assertEquals(expectedAuth, lastAuthHeader.get());
        } finally {
            authClient.getClient()._transport().close();
        }
    }

    @Test
    void plainHttpRemainsUnaffectedByDefaultIgnoreCertsFalse() throws Exception {
        ElasticConfiguration conf = new ElasticConfiguration();
        conf.elasticnodes = "127.0.0.1:" + httpServer.getAddress().getPort();
        conf.elasticEnableSsl = false;
        conf.elasticSocketTimeout = 5000;
        ElasticClient elasticClient = new ElasticClient(conf);
        try {
            assertTrue(elasticClient.indexExists("test"));
        } finally {
            elasticClient.getClient()._transport().close();
        }
    }
}
