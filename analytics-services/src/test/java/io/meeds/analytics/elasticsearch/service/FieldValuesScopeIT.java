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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.services.listener.ListenerService;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.elasticsearch.AbstractElasticsearchIT;
import io.meeds.analytics.elasticsearch.storage.ElasticsearchAnalyticsStorage;
import io.meeds.analytics.elasticsearch.storage.ElasticsearchConfiguration;
import io.meeds.analytics.model.StatisticFieldValue;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilter;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilterType;
import io.meeds.analytics.service.CollaborativeActivityServiceImpl;

/**
 * The values of a field counted over a scope, and capped, executed against a
 * real engine: the terms aggregation the settings drawer's value list is
 * built on, with the scope's {@code spaceId} clause beside it and the size the
 * service caps. The field is mapped as the dynamic mapping types a free text
 * (a {@code text} with a {@code keyword} sub-field), the shape the stored AI
 * tool outputs have. A unit test on the request body cannot show the engine
 * accepting the composed request, nor that an unscoped read really does list
 * another space's values.
 * <p>
 * Same harness as {@link CollaborativeActivityFilterIT}: the suite's own
 * {@code it_analytics*} names, the storage's own client for the queries, the
 * JDK client to prepare the cluster.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FieldValuesScopeIT extends AbstractElasticsearchIT {

  private static final String           PREFIX         = "it_analytics";

  private static final String           ALIAS          = PREFIX + "_alias";

  private static final String           TEMPLATE       = PREFIX + "_template";

  private static final long             INDEX_PER_DAYS = 7;

  private static final String           FIELD          = "aiToolOutput";

  private final HttpClient              client         = HttpClient.newBuilder()
                                                                   .connectTimeout(Duration.ofSeconds(5))
                                                                   .build();

  @Mock
  private ElasticsearchConfiguration    configuration;

  @Mock
  private ListenerService               listenerService;

  @Mock
  private SettingService                settingService;

  private ElasticsearchAnalyticsStorage storage;

  private ElasticsearchAnalyticsService service;

  @BeforeEach
  void setUp() throws Exception {
    when(configuration.getUrlClient()).thenReturn(elasticsearchUrl());
    when(configuration.getIndexPrefix()).thenReturn(PREFIX);
    when(configuration.getIndexAlias()).thenReturn(ALIAS);
    when(configuration.getIndexTemplateName()).thenReturn(TEMPLATE);
    when(configuration.getIndexPerDays()).thenReturn(INDEX_PER_DAYS);
    when(configuration.getMaxIndexCount()).thenReturn(500L);

    storage = new ElasticsearchAnalyticsStorage();
    ReflectionTestUtils.setField(storage, "elasticsearchConfiguration", configuration);
    ReflectionTestUtils.setField(storage, "listenerService", listenerService);
    ReflectionTestUtils.setField(storage, "httpClient", HttpClientBuilder.create().build());

    service = new ElasticsearchAnalyticsService();
    ReflectionTestUtils.setField(service, "elasticsearchStorage", storage);
    ReflectionTestUtils.setField(service, "settingService", settingService);
    ReflectionTestUtils.setField(service, "collaborativeActivityService", new CollaborativeActivityServiceImpl());
    ReflectionTestUtils.setField(service, "aggregationReturnedDocumentsSize", 200);

    cleanCluster();
    createIndex(currentIndex());
    index(currentIndex(), 1, "5", "the minutes of space five");
    index(currentIndex(), 2, "5", "the minutes of space five");
    index(currentIndex(), 3, "5", "a summary written in space five");
    index(currentIndex(), 4, "6", "the minutes of space six");
    index(currentIndex(), 5, "0", "what the assistant wrote for someone, outside any space");
    send("POST", "/" + ALIAS + "/_refresh", null);
    service.mergeIndicesMappings(storage.retrieveAllAnalyticsIndexesMapping());
  }

  @AfterEach
  void tearDown() throws Exception {
    cleanCluster();
  }

  @Test
  void theValuesOfASpaceAreCountedOverThatSpacesSamplesOnly() {
    List<StatisticFieldValue> values = service.retrieveFieldValues(FIELD,
                                                                   20,
                                                                   List.of(new AnalyticsFieldFilter("spaceId",
                                                                                                    AnalyticsFieldFilterType.EQUAL,
                                                                                                    "5")));

    assertEquals(Map.of("the minutes of space five", 2L, "a summary written in space five", 1L), counts(values),
                 "no value, nor count, of another space or of a sample outside any space");
  }

  @Test
  void theUnscopedFormListsTheValuesOfEverySpace() {
    List<StatisticFieldValue> values = service.retrieveFieldValues(FIELD, 20);

    assertEquals(Set.of("the minutes of space five",
                        "a summary written in space five",
                        "the minutes of space six",
                        "what the assistant wrote for someone, outside any space"),
                 counts(values).keySet(),
                 "what a scope exists to keep from a viewer");
  }

  @Test
  void aLimitBeyondTheBoundAnswersNoMoreValuesThanTheBound() throws Exception {
    StringBuilder bulk = new StringBuilder();
    for (int i = 0; i < AnalyticsService.MAX_FIELD_VALUES + 5; i++) {
      bulk.append("{\"index\":{\"_index\":\"").append(currentIndex()).append("\"}}\n")
          .append(new JSONObject(Map.of("id", 100 + i, "spaceId", "9", FIELD, "distinct value " + i)))
          .append('\n');
    }
    HttpResponse<String> response = send("POST", "/_bulk?refresh=true", bulk.toString());
    assertEquals(200, response.statusCode(), response::body);
    assertTrue(!new JSONObject(response.body()).getBoolean("errors"), response::body);

    assertEquals(AnalyticsService.MAX_FIELD_VALUES, service.retrieveFieldValues(FIELD, Integer.MAX_VALUE).size());
    assertEquals(AnalyticsService.MAX_FIELD_VALUES,
                 service.retrieveFieldValues(FIELD,
                                             100_000,
                                             List.of(new AnalyticsFieldFilter("spaceId", AnalyticsFieldFilterType.EQUAL, "9")))
                        .size(),
                 "the scoped form is capped as the unscoped one");
    assertEquals(20, service.retrieveFieldValues(FIELD, 20).size(), "what the drawer asks for is answered in full");
  }

  private static Map<String, Long> counts(List<StatisticFieldValue> values) {
    return values.stream().collect(Collectors.toMap(StatisticFieldValue::getValue, StatisticFieldValue::getCount));
  }

  private void index(String index, int id, String spaceId, String value) throws Exception {
    JSONObject event = new JSONObject(Map.of("id", id, "spaceId", spaceId, FIELD, value));
    event.put("timestamp", System.currentTimeMillis());
    HttpResponse<String> response = send("PUT", "/" + index + "/_doc/" + id, event.toString());
    assertTrue(response.statusCode() == 200 || response.statusCode() == 201, response::body);
  }

  /** Mapped as the shipped template does, the free text field as the dynamic mapping types it */
  private void createIndex(String index) throws Exception {
    HttpResponse<String> response = send("PUT", "/" + index, """
        {"aliases":{"%s":{"is_write_index":true}},
         "settings":{"number_of_shards":1,"number_of_replicas":0},
         "mappings":{"properties":{
           "id":{"type":"long"}, "timestamp":{"type":"date","format":"epoch_millis"},
           "spaceId":{"type":"keyword"},
           "%s":{"type":"text","fields":{"keyword":{"type":"keyword","ignore_above":256}}}}}}
        """.formatted(ALIAS, FIELD));
    assertEquals(200, response.statusCode(), response::body);
  }

  /** Same arithmetic as the storage, so the test owns the index it writes to */
  private static String currentIndex() {
    long periodMs = INDEX_PER_DAYS * 86400000L;
    long periodStart = System.currentTimeMillis() / periodMs * periodMs;
    return PREFIX + "_"
        + ElasticsearchAnalyticsStorage.DAY_DATE_FORMATTER.format(Instant.ofEpochMilli(periodStart).atZone(ZoneOffset.UTC));
  }

  private void cleanCluster() throws Exception {
    HttpResponse<String> indices = send("GET", "/" + PREFIX + "_*?allow_no_indices=true", null);
    assertEquals(200, indices.statusCode(), indices::body);
    for (String index : new JSONObject(indices.body()).keySet()) {
      HttpResponse<String> deleted = send("DELETE", "/" + index, null);
      assertEquals(200, deleted.statusCode(), deleted::body);
    }
  }

  private HttpResponse<String> send(String method, String path, String body) throws IOException, InterruptedException {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(elasticsearchUrl() + path))
                                             .timeout(Duration.ofSeconds(30))
                                             .header("Content-Type", "application/json");
    request.method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body));
    return client.send(request.build(), BodyHandlers.ofString());
  }

}
