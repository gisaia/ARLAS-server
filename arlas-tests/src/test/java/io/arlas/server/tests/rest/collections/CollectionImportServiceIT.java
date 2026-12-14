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

package io.arlas.server.tests.rest.collections;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.arlas.server.core.model.CollectionOrganisations;
import io.arlas.server.core.model.CollectionReference;
import io.arlas.server.core.model.CollectionReferenceParameters;
import io.arlas.server.core.model.DublinCoreElementName;
import io.arlas.server.core.model.Inspire;
import io.arlas.server.tests.AbstractTestWithCollection;
import io.arlas.server.tests.DataSetTool;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static io.arlas.commons.rest.utils.ServerConstants.COLUMN_FILTER;
import static io.restassured.RestAssured.given;
import static io.restassured.RestAssured.when;
import static org.hamcrest.Matchers.contains;

public class CollectionImportServiceIT extends AbstractTestWithCollection {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private static String collectionJson(String name, Boolean isPublic) {
        CollectionReferenceParameters params = new CollectionReferenceParameters();
        params.indexName = DataSetTool.DATASET_INDEX_NAME;
        params.idPath = DataSetTool.DATASET_ID_PATH;
        params.geometryPath = DataSetTool.DATASET_GEOMETRY_PATH;
        params.centroidPath = DataSetTool.DATASET_CENTROID_PATH;
        params.timestampPath = DataSetTool.DATASET_TIMESTAMP_PATH;
        params.inspire = new Inspire();
        params.inspire.lineage = DataSetTool.DATASET_INSPIRE_LINEAGE;
        params.inspire.topicCategories = Arrays.asList(DataSetTool.DATASET_INSPIRE_TOPIC_CATEGORY);
        params.dublinCoreElementName = new DublinCoreElementName();
        params.dublinCoreElementName.title = DataSetTool.DATASET_DUBLIN_CORE_TITLE;
        params.dublinCoreElementName.description = DataSetTool.DATASET_DUBLIN_CORE_DESCRIPTION;
        params.dublinCoreElementName.language = DataSetTool.DATASET_DUBLIN_CORE_LANGUAGE;
        if (isPublic != null) {
            params.collectionOrganisations = new CollectionOrganisations();
            params.collectionOrganisations.owner = "orgA";
            params.collectionOrganisations.sharedWith = Collections.emptyList();
            params.collectionOrganisations.isPublic = isPublic;
        }
        CollectionReference collection = new CollectionReference();
        collection.collectionName = name;
        collection.params = params;
        try {
            return OBJECT_MAPPER.writeValueAsString(collection);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    public void importRejectsUnauthorizedCollectionEvenWhenIsPublicTrue() {
        String payload = "[" + collectionJson("import_secret_col", true) + "]";
        given().header(COLUMN_FILTER, "allowed_col:*")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(403);
        when().get(arlasPath + "collections/import_secret_col")
                .then().statusCode(404);
    }

    @Test
    public void importAllowsCollectionWhenDummyColumnFilterIsSetForPublicRoute() {
        String payload = "[" + collectionJson("import_public_route_col", false) + "]";
        given().header(COLUMN_FILTER, "dummy:*")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(200)
                .body("collection_name", contains("import_public_route_col"));
        when().delete(arlasPath + "collections/import_public_route_col")
                .then().statusCode(200);
    }

    @Test
    public void importRejectsUnauthorizedCollectionWhenOrganisationsIsNull() {
        String payload = "[" + collectionJson("import_null_org_col", null) + "]";
        given().header(COLUMN_FILTER, "allowed_col:*")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(403);
        when().get(arlasPath + "collections/import_null_org_col")
                .then().statusCode(404);
    }

    @Test
    public void importRejectsBlankColumnFilterEvenWhenIsPublicTrue() {
        String payload = "[" + collectionJson("import_blank_cf_col", true) + "]";
        given().header(COLUMN_FILTER, "   ")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(403);
        when().get(arlasPath + "collections/import_blank_cf_col")
                .then().statusCode(404);
    }

    @Test
    public void importRejectsEntireBatchWhenAnyCollectionIsUnauthorized() {
        String payload = "["
                + collectionJson("import_batch_allowed", false)
                + ","
                + collectionJson("import_batch_secret", true)
                + "]";
        given().header(COLUMN_FILTER, "import_batch_allowed:*")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(403);
        when().get(arlasPath + "collections/import_batch_allowed")
                .then().statusCode(404);
        when().get(arlasPath + "collections/import_batch_secret")
                .then().statusCode(404);
    }

    @Test
    public void importAllowsAuthorizedCollectionWithMultipleColumnFilters() {
        String payload = "[" + collectionJson("import_col2", false) + "]";
        given().header(COLUMN_FILTER, "import_col1:*,import_col2:*")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(200)
                .body("collection_name", contains("import_col2"));
        when().delete(arlasPath + "collections/import_col2")
                .then().statusCode(200);
    }

    @Test
    public void importSupportsWildcardPrefixMatching() {
        String payload = "[" + collectionJson("import_wild_1", false) + "]";
        given().header(COLUMN_FILTER, "import_wild_*:*")
                .multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(200)
                .body("collection_name", contains("import_wild_1"));
        when().delete(arlasPath + "collections/import_wild_1")
                .then().statusCode(200);
    }

    @Test
    public void importAllowsAllCollectionsWhenColumnFilterIsAbsent() {
        String payload = "[" + collectionJson("import_any_col", false) + "]";
        given().multiPart("file", payload)
                .when().post(arlasPath + "collections/_import")
                .then().statusCode(200)
                .body("collection_name", contains("import_any_col"));
        when().delete(arlasPath + "collections/import_any_col")
                .then().statusCode(200);
    }

    @Override
    protected String getUrlPath(String collection) {
        return arlasPath + "/collections/" + collection;
    }
}
