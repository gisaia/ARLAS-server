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

package io.arlas.commons.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.arlas.commons.exceptions.ArlasConfigurationException;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;


public class ArlasCorsConfiguration {

    @JsonProperty("enabled")
    public Boolean enabled;
    @JsonProperty("allowed_origins")
    public String allowedOrigins;
    @JsonProperty("allowed_headers")
    public String allowedHeaders;
    @JsonProperty("allowed_methods")
    public String allowedMethods;
    @JsonProperty("allowed_credentials")
    public boolean allowedCredentials;
    @JsonProperty("exposed_headers")
    public String exposedHeaders;

    public void check() throws ArlasConfigurationException {
        if (!Boolean.TRUE.equals(enabled) || !allowedCredentials) {
            return;
        }
        if (allowedOrigins == null || allowedOrigins.isBlank()) {
            throw new ArlasConfigurationException(
                    "CORS allowed_origins must be explicitly configured when allowed_credentials is true.");
        }
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
        if (origins.isEmpty()) {
            throw new ArlasConfigurationException(
                    "CORS allowed_origins must be explicitly configured when allowed_credentials is true.");
        }
        for (String origin : origins) {
            if ("*".equals(origin)) {
                throw new ArlasConfigurationException(
                        "CORS allowed_origins cannot contain wildcard '*' when allowed_credentials is true.");
            }
        }
    }
}
