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

package io.arlas.server.tests.filter;

import io.arlas.commons.cache.NoCacheManager;
import io.arlas.commons.config.ArlasAuthConfiguration;
import io.arlas.filter.impl.AbstractPolicyEnforcer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.Response;
import org.glassfish.jersey.internal.util.collection.StringKeyIgnoreCaseMultivaluedMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static io.arlas.commons.rest.utils.ServerConstants.COLUMN_FILTER;
import static io.arlas.commons.rest.utils.ServerConstants.PARTITION_FILTER;
import static io.arlas.filter.impl.AbstractPolicyEnforcer.DUMMY_COLUMN_FILTER;
import static org.junit.jupiter.api.Assertions.*;

public class AbstractPolicyEnforcerTest {

    private static class StubPolicyEnforcer extends AbstractPolicyEnforcer {
        private final boolean throwOnToken;
        private final String subject;
        private final Set<String> permissions;
        private final Map<String, Object> roles;

        StubPolicyEnforcer(boolean throwOnToken, String subject, Set<String> permissions, Map<String, Object> roles) {
            this.injectPermissions = false;
            this.throwOnToken = throwOnToken;
            this.subject = subject;
            this.permissions = permissions;
            this.roles = roles;
        }

        @Override
        protected Object getObjectToken(String accessToken, String orgFilter) {
            if (throwOnToken) {
                throw new RuntimeException("invalid token");
            }
            return accessToken;
        }

        @Override
        protected String getSubject(Object token) {
            return subject;
        }

        @Override
        protected Optional<String> getSubjectEmail(Object token) {
            return Optional.empty();
        }

        @Override
        protected Map<String, Object> getRolesClaim(Object token, Optional<String> org) {
            return roles;
        }

        @Override
        protected Set<String> getPermissionsClaim(Object token) {
            return new HashSet<>(permissions);
        }
    }

    private ArlasAuthConfiguration buildAuthConf(String headerUser, String headerGroup) {
        ArlasAuthConfiguration conf = new ArlasAuthConfiguration();
        conf.publicUris = List.of("collections.*:GET");
        conf.headerUser = headerUser;
        conf.headerGroup = headerGroup;
        conf.anonymousValue = "anonymous";
        return conf;
    }

    private AbstractPolicyEnforcer createEnforcer(ArlasAuthConfiguration conf, StubPolicyEnforcer enforcer) throws Exception {
        enforcer.setAuthConf(conf);
        enforcer.setCacheManager(new NoCacheManager(60));
        enforcer.setCacheTimeout(60);

        HttpServletRequest req = (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getRemoteAddr" -> "127.0.0.1";
                    case "getQueryString" -> null;
                    case "getRequestURI" -> "/arlas/collections";
                    default -> null;
                }
        );
        Field requestField = AbstractPolicyEnforcer.class.getDeclaredField("request");
        requestField.setAccessible(true);
        requestField.set(enforcer, req);
        return enforcer;
    }

    private ContainerRequestContext createContext(MultivaluedMap<String, String> headers, AtomicReference<Response> aborted) {
        Map<String, Object> properties = new HashMap<>();
        return (ContainerRequestContext) Proxy.newProxyInstance(
                ContainerRequestContext.class.getClassLoader(),
                new Class<?>[]{ContainerRequestContext.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getHeaders" -> headers;
                    case "getHeaderString" -> {
                        List<String> values = headers.get((String) args[0]);
                        yield values == null ? null : String.join(",", values);
                    }
                    case "abortWith" -> {
                        aborted.set((Response) args[0]);
                        yield null;
                    }
                    case "setProperty" -> {
                        properties.put((String) args[0], args[1]);
                        yield null;
                    }
                    case "getProperty" -> properties.get((String) args[0]);
                    default -> null;
                }
        );
    }

    @Test
    public void publicRouteNoTokenStripsSpoofedHeaders() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, null, Set.of(), Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(COLUMN_FILTER, "*:*");
        headers.add(PARTITION_FILTER, "f=secret:eq:1");
        headers.add("arlas-user", "spoofed-admin");
        headers.add("arlas-groups", "group/admin");

        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "GET", "collections/private", "/arlas/collections/private");

        assertNull(aborted.get(), "Public route without token should not be aborted");
        assertEquals(List.of(DUMMY_COLUMN_FILTER), headers.get(COLUMN_FILTER));
        assertNull(headers.get(PARTITION_FILTER));
        assertNull(headers.get("arlas-user"));
        assertNull(headers.get("arlas-groups"));
    }

    @Test
    public void publicRouteInvalidTokenStripsMixedCaseSpoofedHeaders() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(true, null, Set.of(), Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token");
        headers.add("Column-Filter", "*:*");
        headers.add("PARTITION-FILTER", "f=secret:eq:1");
        headers.add("Arlas-User", "spoofed-admin");
        headers.add("ARLAS-GROUPS", "group/admin");

        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "GET", "collections/private", "/arlas/collections/private");

        assertNull(aborted.get(), "Public route with invalid token should fall back to public access");
        assertEquals(List.of(DUMMY_COLUMN_FILTER), headers.get(COLUMN_FILTER));
        assertNull(headers.get(PARTITION_FILTER));
        assertNull(headers.get("arlas-user"));
        assertNull(headers.get("arlas-groups"));
    }

    @Test
    public void optionsNoTokenStripsSpoofedHeaders() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, null, Set.of(), Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(COLUMN_FILTER, "*:*");
        headers.add(PARTITION_FILTER, "f=secret:eq:1");
        headers.add("arlas-user", "spoofed-admin");
        headers.add("arlas-groups", "group/admin");

        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "OPTIONS", "explore/private/_search", "/arlas/explore/private/_search");

        assertNull(aborted.get());
        assertEquals(List.of(DUMMY_COLUMN_FILTER), headers.get(COLUMN_FILTER));
        assertNull(headers.get(PARTITION_FILTER));
        assertNull(headers.get("arlas-user"));
        assertNull(headers.get("arlas-groups"));
    }

    @Test
    public void publicRouteNoTokenAllowsPublicAccess() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, null, Set.of(), Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "GET", "collections", "/arlas/collections");

        assertNull(aborted.get());
        assertEquals(List.of(DUMMY_COLUMN_FILTER), headers.get(COLUMN_FILTER));
    }

    @Test
    public void authenticatedRouteReplacesSpoofedHeadersWithVerifiedClaims() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        Set<String> perms = Set.of(
                "r:collections.*:GET",
                "h:column-filter:allowed_col:*",
                "h:partition-filter:f=tenant:eq:acme"
        );
        Map<String, Object> roles = Map.of("acme", List.of("group/config.json/teamA", "role/arlas/user"));
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, "real-user-123", perms, roles));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(HttpHeaders.AUTHORIZATION, "Bearer valid.jwt.token");
        headers.add(COLUMN_FILTER, "*:*");
        headers.add(PARTITION_FILTER, "f=tenant:eq:victim");
        headers.add("arlas-user", "spoofed-admin");
        headers.add("arlas-groups", "group/admin");

        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "GET", "collections", "/arlas/collections");

        assertNull(aborted.get());
        assertEquals(List.of("allowed_col:*"), headers.get(COLUMN_FILTER));
        assertEquals(List.of("f=tenant:eq:acme"), headers.get(PARTITION_FILTER));
        assertEquals(List.of("real-user-123"), headers.get("arlas-user"));
        assertEquals(List.of("group/config.json/teamA"), headers.get("arlas-groups"));
    }

    @Test
    public void nonPublicRouteNoTokenIsRejectedWith401() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, null, Set.of(), Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(COLUMN_FILTER, "*:*");
        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "POST", "collections/private", "/arlas/collections/private");

        assertNotNull(aborted.get());
        assertEquals(Response.Status.UNAUTHORIZED.getStatusCode(), aborted.get().getStatus());
        assertNull(headers.get(COLUMN_FILTER));
    }

    @Test
    public void nullIdentityHeaderConfigDoesNotThrow() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf(null, null);
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, null, Set.of(), Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(COLUMN_FILTER, "*:*");
        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "GET", "collections", "/arlas/collections");

        assertNull(aborted.get());
        assertEquals(List.of(DUMMY_COLUMN_FILTER), headers.get(COLUMN_FILTER));
    }
}
