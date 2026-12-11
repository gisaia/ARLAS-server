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

package io.arlas.server.tests.rest.explore;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.arlas.server.core.model.enumerations.OperatorEnum;
import io.arlas.server.core.model.request.Expression;
import io.arlas.server.core.model.request.Filter;
import io.arlas.server.core.model.request.MultiValueFilter;
import io.arlas.server.tests.AbstractTestWithCollection;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static io.arlas.commons.rest.utils.ServerConstants.COLUMN_FILTER;
import static io.arlas.commons.rest.utils.ServerConstants.PARTITION_FILTER;
import static io.restassured.RestAssured.given;
import static io.restassured.RestAssured.when;
import static org.hamcrest.Matchers.*;

public class RawServiceIT extends AbstractTestWithCollection {

    private static final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    public void testGetArlasHit() throws Exception {

        // GET existing document (flat == false)
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty()));

        // GET existing document (flat == true)
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.empty()),
                FLATTEN_CHAR);
    }

    @Test
    public void testGetArlasHitWithInvalidCollection() throws Exception {
        when().get(getUrlPath("foo") + "/0-0")
                .then().statusCode(404);
    }

    @Test
    public void testGetArlasHitWithInvalidIdentifier() throws Exception {
        when().get(getUrlPath(COLLECTION_NAME) + "/foo")
                .then().statusCode(404);
    }

    @Test
    public void testGetArlasHitWithEmptyColumnFilter() throws Exception {
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty()));

        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.empty()),
                FLATTEN_CHAR);
    }


    @Test
    public void testGetArlasHitWithColumnFilter() throws Exception {
        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of("id")));

        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of("id")),
                FLATTEN_CHAR);
    }

    @Test
    public void testGetArlasHitCollectionBasedColumnFiltering() throws Exception {
        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of("id")));
        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of("id")),
                FLATTEN_CHAR);

        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of(COLLECTION_NAME + ":id")));
        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of(COLLECTION_NAME + ":id")),
                FLATTEN_CHAR);

        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of(COLLECTION_NAME + ":id,fullname")));
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of(COLLECTION_NAME + ":id,fullname")),
                FLATTEN_CHAR);

        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of(COLLECTION_NAME + ":id,notExisting:fullname")));
        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of(COLLECTION_NAME + ":id,notExisting:fullname")),
                FLATTEN_CHAR);

        handleUnavailableCollection(givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of("notExisting:fullname")));
        handleUnavailableCollection(givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of("notExisting:fullname")));
        handleUnavailableCollection(givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of("")));
    }

    @Test
    public void testGetArlasHitWithPartitionFilter() throws Exception {
        Filter matchingFilter = new Filter();
        matchingFilter.f = Collections.singletonList(new MultiValueFilter<>(new Expression("params.job", OperatorEnum.eq, "Dancer")));
        String serializedMatching = objectMapper.writeValueAsString(matchingFilter);

        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty(), Optional.of(serializedMatching)));
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.empty(), Optional.of(serializedMatching)),
                FLATTEN_CHAR);

        Filter nonMatchingFilter = new Filter();
        nonMatchingFilter.f = Collections.singletonList(new MultiValueFilter<>(new Expression("params.job", OperatorEnum.eq, "Actor")));
        String serializedNonMatching = objectMapper.writeValueAsString(nonMatchingFilter);

        givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty(), Optional.of(serializedNonMatching))
                .statusCode(404);
        givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.empty(), Optional.of(serializedNonMatching))
                .statusCode(404);
    }

    @Test
    public void testGetArlasHitWithMultiCollectionPartitionFilter() throws Exception {
        Filter matchingFilter = new Filter();
        matchingFilter.f = Collections.singletonList(new MultiValueFilter<>(new Expression("params.job", OperatorEnum.eq, "Dancer")));
        Map<String, Filter> matchingMulti = new HashMap<>();
        matchingMulti.put(COLLECTION_NAME, matchingFilter);
        String serializedMatching = objectMapper.writeValueAsString(matchingMulti);

        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty(), Optional.of(serializedMatching)));
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.empty(), Optional.of(serializedMatching)),
                FLATTEN_CHAR);

        Filter nonMatchingFilter = new Filter();
        nonMatchingFilter.f = Collections.singletonList(new MultiValueFilter<>(new Expression("params.job", OperatorEnum.eq, "Actor")));
        Map<String, Filter> nonMatchingMulti = new HashMap<>();
        nonMatchingMulti.put(COLLECTION_NAME, nonMatchingFilter);
        String serializedNonMatching = objectMapper.writeValueAsString(nonMatchingMulti);

        givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty(), Optional.of(serializedNonMatching))
                .statusCode(404);

        // Partition filter targeting another collection should not filter out documents in COLLECTION_NAME
        Map<String, Filter> otherCollectionMulti = new HashMap<>();
        otherCollectionMulti.put("notExisting", nonMatchingFilter);
        handleRawQuery(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty(),
                        Optional.of(objectMapper.writeValueAsString(otherCollectionMulti))));
    }

    @Test
    public void testGetArlasHitWithPartitionAndColumnFilter() throws Exception {
        Filter matchingFilter = new Filter();
        matchingFilter.f = Collections.singletonList(new MultiValueFilter<>(new Expression("params.job", OperatorEnum.eq, "Dancer")));
        String serializedMatching = objectMapper.writeValueAsString(matchingFilter);

        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of(COLLECTION_NAME + ":id"), Optional.of(serializedMatching)));
        handleRawQueryWithColumnsFiltered(
                givenRawQuery("/ID__170__20DI", Optional.of(Boolean.TRUE), Optional.of(COLLECTION_NAME + ":id"), Optional.of(serializedMatching)),
                FLATTEN_CHAR);

        handleUnavailableCollection(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of("notExisting:fullname"), Optional.of(serializedMatching)));
        handleUnavailableCollection(
                givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of(""), Optional.of(serializedMatching)));

        Filter nonMatchingFilter = new Filter();
        nonMatchingFilter.f = Collections.singletonList(new MultiValueFilter<>(new Expression("params.job", OperatorEnum.eq, "Actor")));
        givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.of(COLLECTION_NAME + ":id"),
                Optional.of(objectMapper.writeValueAsString(nonMatchingFilter)))
                .statusCode(404);
    }

    @Test
    public void testGetArlasHitWithInvalidPartitionFilter() {
        givenRawQuery("/ID__170__20DI", Optional.empty(), Optional.empty(), Optional.of("{invalid-json"))
                .statusCode(400);
    }

    @Test
    public void testGetArlasHitRespectsCollectionFilter() {
        // ID__170__20DI has params.job == "Dancer", excluded by COLLECTION_NAME_ACTOR filter (params.job:eq:Actor)
        when().get(getUrlPath(COLLECTION_NAME_ACTOR) + "/ID__170__20DI")
                .then().statusCode(404);

        // ID_0_0DI has params.job == "Actor", included by COLLECTION_NAME_ACTOR
        when().get(getUrlPath(COLLECTION_NAME_ACTOR) + "/ID_0_0DI")
                .then().statusCode(200)
                .body("md.id", equalTo("ID_0_0DI"))
                .body("data.id", equalTo("ID_0_0DI"))
                .body("data.params.job", equalTo("Actor"));
    }

    @Override
    protected String getUrlPath(String collection) {
        return arlasPath + "explore/" + collection;
    }

    private void handleRawQuery(ValidatableResponse response) {
        handleRawQuery(response, ".");
    }

    private void handleRawQuery(ValidatableResponse response, String separator) {
        response.statusCode(200)
                .body("md.id", equalTo("ID__170__20DI"))
                .body("data.geo_params" + separator + "centroid", equalTo("-20,-170"))
                .body("data.id", equalTo("ID__170__20DI"))
                .body("data.fullname", equalTo("My name is ID__170__20DI"))
                .body("data.params" + separator + "startdate", equalTo(813400))
                .body("data.params" + separator + "city", isEmptyOrNullString());
    }

    private void handleRawQueryWithColumnsFiltered(ValidatableResponse response) {
        handleRawQueryWithColumnsFiltered(response, ".");
    }

    private void handleRawQueryWithColumnsFiltered(ValidatableResponse response, String separator) {
        response.statusCode(200)
                .body("md.id", equalTo("ID__170__20DI"))
                .body("data.geo_params" + separator + "centroid", equalTo("-20,-170"))
                .body("data.id", equalTo("ID__170__20DI"))
                .body("data.fullname", isEmptyOrNullString())
                .body("data.params" + separator + "startdate", equalTo(813400))
                .body("data.params" + separator + "city", isEmptyOrNullString());
    }

    private void handleUnavailableCollection(ValidatableResponse then) {
        then.statusCode(403)
                .body(stringContainsInOrder(Arrays.asList("collection", "available")));
    }

    private ValidatableResponse givenRawQuery(String identifier, Optional<Boolean> flatParam, Optional<String> columnFilter) {
        return givenRawQuery(identifier, flatParam, columnFilter, Optional.empty());
    }

    private ValidatableResponse givenRawQuery(String identifier, Optional<Boolean> flatParam, Optional<String> columnFilter, Optional<String> partitionFilter) {
        RequestSpecification given = given();
        flatParam.ifPresent(fp -> given.param("flat", fp));
        columnFilter.ifPresent(cf -> given.header(COLUMN_FILTER, cf));
        partitionFilter.ifPresent(pf -> given.header(PARTITION_FILTER, pf));

        return given.when().get(getUrlPath(COLLECTION_NAME) + identifier).then();
    }

}
