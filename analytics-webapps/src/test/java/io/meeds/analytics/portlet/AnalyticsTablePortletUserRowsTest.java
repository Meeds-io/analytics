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

package io.meeds.analytics.portlet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.portlet.PortletException;
import javax.portlet.PortletRequest;
import javax.portlet.ResourceRequest;
import javax.portlet.ResourceResponse;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.SettingService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.provider.OrganizationIdentityProvider;
import org.exoplatform.social.core.identity.provider.SpaceIdentityProvider;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.elasticsearch.service.ElasticsearchAnalyticsService;
import io.meeds.analytics.elasticsearch.storage.ElasticsearchAnalyticsStorage;
import io.meeds.analytics.model.chart.TableColumnItemValue;
import io.meeds.analytics.model.chart.TableColumnResult;
import io.meeds.analytics.model.filter.AnalyticsFilter;
import io.meeds.analytics.model.filter.AnalyticsTableColumnAggregation;
import io.meeds.analytics.model.filter.AnalyticsTableColumnFilter;
import io.meeds.analytics.model.filter.AnalyticsTableFilter;
import io.meeds.analytics.model.filter.aggregation.AnalyticsAggregation;
import io.meeds.analytics.model.filter.aggregation.AnalyticsAggregationType;

/**
 * Pins, through the portlet's resources, that a table whose main column is the
 * {@code userId} terms never lists a space identity, that a table of spaces is
 * left alone, and that the per-viewer scope refusal still applies.
 */
class AnalyticsTablePortletUserRowsTest {

  private static final Map<String, Identity> IDENTITIES = Map.of("1", new Identity(OrganizationIdentityProvider.NAME, "john"),
                                                                 "2", new Identity(SpaceIdentityProvider.NAME, "marketing"),
                                                                 "3", new Identity(OrganizationIdentityProvider.NAME, "mary"),
                                                                 "5", new Identity(OrganizationIdentityProvider.NAME, "paul"));

  private AnalyticsService analyticsService = mock(AnalyticsService.class);

  private ElasticsearchAnalyticsStorage storage;

  private PortletUnderTest portlet(String mainField, AbstractAnalyticsPortlet.SearchScope scope) {
    return new PortletUnderTest(analyticsService, mainField, scope);
  }

  private void rowsAre(String... keys) {
    TableColumnResult result = new TableColumnResult();
    for (String key : keys) {
      result.addItem(new TableColumnItemValue(key, key, null, null, null));
    }
    when(analyticsService.computeTableColumnData(any(),
                                                 any(),
                                                 any(AnalyticsFilter.class),
                                                 any(),
                                                 any(),
                                                 anyInt(),
                                                 anyBoolean())).thenReturn(result);
  }

  /**
   * The analytics service as it runs, over a stubbed Elasticsearch answer: it
   * builds the rows of a limited request with {@code Stream#toList()}, which
   * is read-only, where the mocked service above hands over a list the test
   * built and can change. The stubbed Elasticsearch answer is reduced to the
   * fields the parser reads ({@code buckets[].key}) and, like a terms
   * aggregation, holds at most the {@code size} the request asks for: the
   * first {@code size} keys, in their order.
   */
  private AnalyticsService serviceOverBuckets(String... keys) {
    storage = mock(ElasticsearchAnalyticsStorage.class);
    when(storage.search(anyString())).thenAnswer(invocation -> {
      List<Integer> sizes = sizesOf(new JSONObject(invocation.getArgument(0, String.class)));
      int size = sizes.isEmpty() ? keys.length : Math.min(sizes.get(0), keys.length);
      JSONArray buckets = new JSONArray();
      for (int i = 0; i < size; i++) {
        buckets.put(new JSONObject().put("key", keys[i]).put("doc_count", 1));
      }
      return new JSONObject().put("aggregations",
                                  new JSONObject().put("aggregation_result", new JSONObject().put("buckets", buckets)))
                             .toString();
    });
    ElasticsearchAnalyticsService service = new ElasticsearchAnalyticsService();
    ReflectionTestUtils.setField(service, "elasticsearchStorage", storage);
    ReflectionTestUtils.setField(service, "settingService", mock(SettingService.class));
    return service;
  }

  private ResourceRequest request(String operation) {
    return request(operation, "10");
  }

  private ResourceRequest request(String operation, String limit) {
    ResourceRequest request = mock(ResourceRequest.class);
    when(request.getParameter("operation")).thenReturn(operation);
    when(request.getParameter("column")).thenReturn("0");
    when(request.getParameter("min")).thenReturn("1000");
    when(request.getParameter("max")).thenReturn("2000");
    when(request.getParameter("limit")).thenReturn(limit);
    when(request.getLocale()).thenReturn(java.util.Locale.ENGLISH);
    return request;
  }

  private List<String> readDataKeys(PortletUnderTest portlet) throws Exception {
    return readDataKeys(portlet, "10");
  }

  private List<String> readDataKeys(PortletUnderTest portlet, String limit) throws Exception {
    ResourceResponse response = mock(ResourceResponse.class);
    StringWriter answer = new StringWriter();
    when(response.getWriter()).thenReturn(new PrintWriter(answer));
    portlet.serveResource(request("GET_DATA", limit), response);
    JSONArray items = new JSONObject(answer.toString()).getJSONArray("items");
    return java.util.stream.IntStream.range(0, items.length()).mapToObj(i -> items.getJSONObject(i).getString("key")).toList();
  }

  @Test
  void testAUserTableDropsTheSpaceKeyFromTheData() throws Exception {
    rowsAre("2", "1", "3");
    assertEquals(List.of("1", "3"), readDataKeys(portlet("userId", AbstractAnalyticsPortlet.SearchScope.GLOBAL)));
  }

  @Test
  void testAUserTableWithALimitDropsTheSpaceKeyFromTheServicesReadOnlyRows() throws Exception {
    PortletUnderTest portlet = new PortletUnderTest(serviceOverBuckets("2", "1", "3"),
                                                    "userId",
                                                    AbstractAnalyticsPortlet.SearchScope.GLOBAL);
    assertEquals(List.of("1", "3"), readDataKeys(portlet));
  }

  @Test
  void testAUserTableWidensItsFetchOverTheRealServiceThenTrimsThePageToTheLimit() throws Exception {
    // the first fetch (size 2) holds the space and one user, the widened one
    // (size 4) three users: the page keeps the first two
    PortletUnderTest portlet = new PortletUnderTest(serviceOverBuckets("2", "1", "3", "5"),
                                                    "userId",
                                                    AbstractAnalyticsPortlet.SearchScope.GLOBAL);
    assertEquals(List.of("1", "3"), readDataKeys(portlet, "2"));
    ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
    verify(storage, times(2)).search(queries.capture());
    assertEquals(List.of(List.of(2), List.of(4)), queries.getAllValues().stream().map(q -> sizesOf(new JSONObject(q))).toList());
  }

  /**
   * The non-zero {@code size} of an Elasticsearch request: the terms
   * aggregation's, the hits' being 0.
   */
  private static List<Integer> sizesOf(JSONObject json) {
    List<Integer> sizes = new java.util.ArrayList<>();
    for (String key : json.keySet()) {
      Object value = json.get(key);
      if ("size".equals(key) && value instanceof Integer size && size != 0) {
        sizes.add(size);
      } else if (value instanceof JSONObject child) {
        sizes.addAll(sizesOf(child));
      } else if (value instanceof JSONArray array) {
        for (int i = 0; i < array.length(); i++) {
          if (array.get(i) instanceof JSONObject child) {
            sizes.addAll(sizesOf(child));
          }
        }
      }
    }
    return sizes;
  }

  @Test
  void testASpaceTableKeepsItsSpaceKeys() throws Exception {
    rowsAre("2", "1", "3");
    assertEquals(List.of("2", "1", "3"), readDataKeys(portlet("spaceId", AbstractAnalyticsPortlet.SearchScope.GLOBAL)));
  }

  @Test
  void testTheScopeRefusalStillRaisesAPortletException() {
    rowsAre("2", "1", "3");
    PortletException error = assertThrows(PortletException.class,
                                          () -> readDataKeys(portlet("userId", AbstractAnalyticsPortlet.SearchScope.NONE)));
    assertEquals("Not allowed to access information", error.getMessage());
  }

  @Test
  void testTheExportDropsTheSpaceRows() throws Exception {
    rowsAre("2", "1", "3");
    ResourceResponse response = mock(ResourceResponse.class);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    when(response.getPortletOutputStream()).thenReturn(out);
    ResourceRequest request = request("EXPORT_EXCEL");
    portlet("userId", AbstractAnalyticsPortlet.SearchScope.GLOBAL).serveResource(request, response);
    try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
      Sheet sheet = workbook.getSheetAt(0);
      assertEquals(2, sheet.getLastRowNum(), "the header and the two user rows, the space row is not listed");
    }
  }

  @Test
  void testTheExportDropsTheSpaceRowsOfTheServicesReadOnlyRows() throws Exception {
    ResourceResponse response = mock(ResourceResponse.class);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    when(response.getPortletOutputStream()).thenReturn(out);
    new PortletUnderTest(serviceOverBuckets("2", "1", "3"),
                         "userId",
                         AbstractAnalyticsPortlet.SearchScope.GLOBAL).serveResource(request("EXPORT_EXCEL"), response);
    try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(out.toByteArray()))) {
      assertEquals(2, workbook.getSheetAt(0).getLastRowNum(), "the header and the two user rows, the space row is not listed");
    }
  }

  private static final class PortletUnderTest extends AnalyticsTablePortlet {

    private final AnalyticsService                   service;

    private final AnalyticsTableFilter               filter = new AnalyticsTableFilter();

    private final AbstractAnalyticsPortlet.SearchScope scope;

    PortletUnderTest(AnalyticsService service, String mainField, AbstractAnalyticsPortlet.SearchScope scope) {
      this.service = service;
      this.scope = scope;
      AnalyticsTableColumnFilter main = new AnalyticsTableColumnFilter();
      AnalyticsTableColumnAggregation aggregation = new AnalyticsTableColumnAggregation();
      AnalyticsAggregation termsAggregation = new AnalyticsAggregation();
      termsAggregation.setType(AnalyticsAggregationType.TERMS);
      termsAggregation.setField(mainField);
      aggregation.setAggregation(termsAggregation);
      aggregation.setPeriodIndependent(true);
      main.setValueAggregation(aggregation);
      filter.setMainColumn(main);
    }

    @Override
    protected AnalyticsService getAnalyticsService() {
      return service;
    }

    @Override
    protected AnalyticsTableFilter getFilterFromPreferences(ResourceRequest request) {
      return filter;
    }

    @Override
    protected SearchScope getSearchScope(PortletRequest request) {
      return scope;
    }

    @Override
    protected Identity getRowIdentity(String identityId) {
      return IDENTITIES.get(identityId);
    }
  }

}
