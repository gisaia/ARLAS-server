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
import io.arlas.filter.core.ArlasClaims;
import io.arlas.filter.impl.AbstractPolicyEnforcer;
import io.opentelemetry.api.trace.Span;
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

import static io.arlas.commons.rest.utils.ServerConstants.ARLAS_ORGANISATION;
import static io.arlas.commons.rest.utils.ServerConstants.ARLAS_ORG_FILTER;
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
        private String lastOrgFilter;

        StubPolicyEnforcer(boolean throwOnToken, String subject, Set<String> permissions, Map<String, Object> roles) {
            this.injectPermissions = false;
            this.throwOnToken = throwOnToken;
            this.subject = subject;
            this.permissions = permissions;
            this.roles = roles;
        }

        @Override
        protected Object getObjectToken(String accessToken, String orgFilter) {
            this.lastOrgFilter = orgFilter;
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

    @Test
    public void authenticatedRouteReplacesSpoofedOrganisationHeaderWithTokenClaim() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        Set<String> perms = Set.of(
                "r:collections.*:PUT",
                "h:arlas-organization:orgA"
        );
        StubPolicyEnforcer stub = new StubPolicyEnforcer(false, "user-orgA", perms, Map.of("orgA", List.of("role/arlas/user")));
        AbstractPolicyEnforcer enforcer = createEnforcer(conf, stub);

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(HttpHeaders.AUTHORIZATION, "Bearer valid.jwt.token");
        headers.add(ARLAS_ORGANISATION, "victim_org");
        headers.add(ARLAS_ORG_FILTER, "orgA");

        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "PUT", "collections/target", "/arlas/collections/target");

        assertNull(aborted.get());
        assertEquals("orgA", headers.getFirst(ARLAS_ORGANISATION));
        assertEquals(List.of("orgA"), headers.get(ARLAS_ORGANISATION));
        assertEquals("orgA", stub.lastOrgFilter);
        assertEquals(List.of("orgA"), headers.get(ARLAS_ORG_FILTER));
    }

    @Test
    public void authenticatedRouteStripsMixedCaseAndMultiValueSpoofedOrganisationHeaders() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");
        Set<String> perms = Set.of(
                "r:collections.*:DELETE"
        );
        AbstractPolicyEnforcer enforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, "user-no-org", perms, Map.of()));

        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();
        headers.add(HttpHeaders.AUTHORIZATION, "Bearer valid.jwt.token");
        headers.add("Arlas-Organization", "victim_org_1");
        headers.add("ARLAS-ORGANIZATION", "victim_org_2");

        AtomicReference<Response> aborted = new AtomicReference<>();
        enforcer.filter(createContext(headers, aborted), "DELETE", "collections/target", "/arlas/collections/target");

        assertNull(aborted.get());
        assertNull(headers.get(ARLAS_ORGANISATION));
    }

    @Test
    public void publicRoutesStripSpoofedOrganisationHeader() throws Exception {
        ArlasAuthConfiguration conf = buildAuthConf("arlas-user", "arlas-groups");

        // Public route without token
        AbstractPolicyEnforcer noTokenEnforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, null, Set.of(), Map.of()));
        MultivaluedMap<String, String> noTokenHeaders = new StringKeyIgnoreCaseMultivaluedMap<>();
        noTokenHeaders.add(ARLAS_ORGANISATION, "victim_org");
        AtomicReference<Response> aborted1 = new AtomicReference<>();
        noTokenEnforcer.filter(createContext(noTokenHeaders, aborted1), "GET", "collections/private", "/arlas/collections/private");
        assertNull(aborted1.get());
        assertNull(noTokenHeaders.get(ARLAS_ORGANISATION));

        // Public route with invalid token
        AbstractPolicyEnforcer invalidTokenEnforcer = createEnforcer(conf,
                new StubPolicyEnforcer(true, null, Set.of(), Map.of()));
        MultivaluedMap<String, String> invalidTokenHeaders = new StringKeyIgnoreCaseMultivaluedMap<>();
        invalidTokenHeaders.add(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token");
        invalidTokenHeaders.add("Arlas-Organization", "victim_org");
        AtomicReference<Response> aborted2 = new AtomicReference<>();
        invalidTokenEnforcer.filter(createContext(invalidTokenHeaders, aborted2), "GET", "collections/private", "/arlas/collections/private");
        assertNull(aborted2.get());
        assertNull(invalidTokenHeaders.get(ARLAS_ORGANISATION));

        // Public route with valid token but no matching rule (public fallback)
        AbstractPolicyEnforcer fallbackEnforcer = createEnforcer(conf,
                new StubPolicyEnforcer(false, "user-1", Set.of("r:other.*:GET"), Map.of()));
        MultivaluedMap<String, String> fallbackHeaders = new StringKeyIgnoreCaseMultivaluedMap<>();
        fallbackHeaders.add(HttpHeaders.AUTHORIZATION, "Bearer valid.jwt.token");
        fallbackHeaders.add(ARLAS_ORGANISATION, "victim_org");
        AtomicReference<Response> aborted3 = new AtomicReference<>();
        fallbackEnforcer.filter(createContext(fallbackHeaders, aborted3), "GET", "collections/private", "/arlas/collections/private");
        assertNull(aborted3.get());
        assertNull(fallbackHeaders.get(ARLAS_ORGANISATION));
    }

    @Test
    public void arlasClaimsInjectHeadersMergesMultiClaims() {
        ArlasClaims claims = new ArlasClaims(List.of(
                "h:arlas-organization:orgA",
                "h:arlas-organization:orgB",
                "h:column-filter:col1:*"
        ));
        MultivaluedMap<String, String> headers = new StringKeyIgnoreCaseMultivaluedMap<>();

        claims.injectHeaders(headers, Span.getInvalid());

        assertEquals(List.of("orgA,orgB"), headers.get(ARLAS_ORGANISATION));
        assertEquals("orgA,orgB", headers.getFirst(ARLAS_ORGANISATION));
        assertEquals(List.of("col1:*"), headers.get(COLUMN_FILTER));
    }
}
