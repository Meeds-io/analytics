/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2026 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package io.meeds.analytics.elasticsearch.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import tools.jackson.databind.ObjectMapper;

import org.exoplatform.commons.api.settings.SettingService;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.elasticsearch.storage.ElasticsearchAnalyticsStorage;
import io.meeds.analytics.model.StatisticFieldMapping;
import io.meeds.analytics.model.StatisticFieldValue;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilter;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilterType;

/**
 * The values of a field are counted over the samples the caller's filters
 * select, and never more of them than {@link AnalyticsService#MAX_FIELD_VALUES}
 * come back. The request body is parsed strictly, as the engine does; what the
 * engine makes of the composed query is the IT's job
 * ({@code FieldValuesScopeIT}).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ElasticsearchAnalyticsServiceFieldValuesTest {

  private static final String           FIELD         = "aiToolOutput";

  private static final ObjectMapper     STRICT_PARSER = new ObjectMapper();

  private static final String           TERMS_ANSWER  = """
      {"took": 1, "hits": {"total": {"value": 5}, "hits": []},
       "aggregations": {"aggregation_result": {"buckets": [
         {"key": "read the minutes", "doc_count": 3},
         {"key": "wrote a summary", "doc_count": 2}]}}}
      """;

  @Mock
  private SettingService                settingService;

  @Mock
  private ElasticsearchAnalyticsStorage elasticsearchStorage;

  private ElasticsearchAnalyticsService service;

  @BeforeEach
  void setUp() {
    service = new ElasticsearchAnalyticsService();
    ReflectionTestUtils.setField(service, "elasticsearchStorage", elasticsearchStorage);
    ReflectionTestUtils.setField(service, "settingService", settingService);
    ReflectionTestUtils.setField(service, "aggregationReturnedDocumentsSize", 200);
    when(elasticsearchStorage.getMappedFieldNames()).thenReturn(Map.of());
    when(elasticsearchStorage.search(anyString())).thenReturn(TERMS_ANSWER);
    setView(Map.of(FIELD, new StatisticFieldMapping(FIELD, "keyword", false),
                   "spaceId", new StatisticFieldMapping("spaceId", "keyword", false)));
  }

  @Test
  void theCallersFiltersSelectTheSamplesTheValuesAreCountedOver() {
    List<StatisticFieldValue> values = service.retrieveFieldValues(FIELD,
                                                                   10,
                                                                   List.of(new AnalyticsFieldFilter("spaceId",
                                                                                                    AnalyticsFieldFilterType.EQUAL,
                                                                                                    "5")));

    JSONArray must = new JSONObject(captureQuery()).getJSONObject("query").getJSONObject("bool").getJSONArray("must");
    assertEquals(1, must.length(), must.toString());
    assertEquals("5", must.getJSONObject(0).getJSONObject("match").getString("spaceId"), "the scope is a clause of the request");
    assertEquals(2, values.size());
    assertEquals("read the minutes", values.getFirst().getValue());
    assertEquals(3, values.getFirst().getCount());
  }

  @Test
  void withoutFiltersTheValuesAreCountedOverEverySample() {
    service.retrieveFieldValues(FIELD, 10);

    assertEquals(0,
                 new JSONObject(captureQuery()).getJSONObject("query").getJSONObject("bool").getJSONArray("must").length(),
                 "the unscoped form keeps counting over the whole index");
  }

  @Test
  void aLimitBeyondTheBoundIsCappedAtTheBound() {
    service.retrieveFieldValues(FIELD, Integer.MAX_VALUE, List.of());

    JSONObject terms = termsOf(captureQuery());
    assertEquals(FIELD, terms.getString("field"));
    assertEquals(AnalyticsService.MAX_FIELD_VALUES, terms.getInt("size"), terms.toString());
  }

  @Test
  void theUnscopedFormIsCappedAsWell() {
    service.retrieveFieldValues(FIELD, 1_000_000);

    assertEquals(AnalyticsService.MAX_FIELD_VALUES, termsOf(captureQuery()).getInt("size"));
  }

  @Test
  void aLimitWithinTheBoundIsKept() {
    service.retrieveFieldValues(FIELD, AnalyticsService.MAX_FIELD_VALUES, List.of());
    assertEquals(AnalyticsService.MAX_FIELD_VALUES, termsOf(captureQuery()).getInt("size"), "the bound itself is allowed");

    service.retrieveFieldValues(FIELD, 20, List.of());
    JSONObject terms = termsOf(lastQuery());
    assertEquals(20, terms.getInt("size"), "what the drawer asks for is not narrowed");
  }

  /**
   * The aggregation falls back to {@code analytics.aggregation.terms.doc_size}
   * for a size that is not positive, a value an operator may set above the
   * bound: the limit is raised to one before it gets there, so the bound holds
   * for every limit.
   */
  @Test
  void aLimitBelowOneIsRaisedToOneInsteadOfFallingBackToTheConfiguredSize() {
    ReflectionTestUtils.setField(service, "aggregationReturnedDocumentsSize", 5 * AnalyticsService.MAX_FIELD_VALUES);

    for (int limit : new int[] { 0, -1, Integer.MIN_VALUE }) {
      service.retrieveFieldValues(FIELD, limit, List.of());
      assertEquals(1, termsOf(lastQuery()).getInt("size"), "limit " + limit);
    }
  }

  @Test
  void theUnscopedFormRaisesALimitBelowOneAsWell() {
    ReflectionTestUtils.setField(service, "aggregationReturnedDocumentsSize", 5 * AnalyticsService.MAX_FIELD_VALUES);

    service.retrieveFieldValues(FIELD, 0);

    assertEquals(1, termsOf(captureQuery()).getInt("size"));
  }

  @Test
  void aLimitOfOneIsKept() {
    service.retrieveFieldValues(FIELD, 1, List.of());

    assertEquals(1, termsOf(captureQuery()).getInt("size"));
    service.retrieveFieldValues(FIELD, 2, List.of());
    assertEquals(2, termsOf(lastQuery()).getInt("size"), "one is the least, not the only value");
  }

  private static JSONObject termsOf(String query) {
    JSONObject aggregations = new JSONObject(query).getJSONObject("aggs");
    JSONObject terms = findTerms(aggregations);
    assertNotNull(terms, query);
    return terms;
  }

  private static JSONObject findTerms(JSONObject json) {
    if (json.has("terms")) {
      return json.getJSONObject("terms");
    }
    for (String key : json.keySet()) {
      Object child = json.get(key);
      if (child instanceof JSONObject object) {
        JSONObject found = findTerms(object);
        if (found != null) {
          return found;
        }
      }
    }
    return null;
  }

  /** The body is checked by a strict parser: the engine refuses a trailing comma org.json accepts. */
  private String captureQuery() {
    ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);
    verify(elasticsearchStorage, atLeastOnce()).search(queryCaptor.capture());
    String generatedQuery = queryCaptor.getValue();
    assertDoesNotThrow(() -> STRICT_PARSER.readTree(generatedQuery), () -> "not well-formed JSON:\n" + generatedQuery);
    assertTrue(generatedQuery.contains("\"size\""), generatedQuery);
    return generatedQuery;
  }

  private String lastQuery() {
    ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);
    verify(elasticsearchStorage, atLeastOnce()).search(queryCaptor.capture());
    return queryCaptor.getAllValues().getLast();
  }

  @SuppressWarnings("unchecked")
  private void setView(Map<String, StatisticFieldMapping> view) {
    ((AtomicReference<Map<String, StatisticFieldMapping>>) ReflectionTestUtils.getField(service,
                                                                                         "esMappings")).set(new HashMap<>(view));
  }

}
