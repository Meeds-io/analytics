/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2024 Meeds Association contact@meeds.io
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
package io.meeds.analytics.api.service;

import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import io.meeds.analytics.model.StatisticData;
import io.meeds.analytics.model.StatisticFieldMapping;
import io.meeds.analytics.model.StatisticFieldValue;
import io.meeds.analytics.model.StatisticWatcher;
import io.meeds.analytics.model.chart.ChartDataList;
import io.meeds.analytics.model.chart.PercentageChartResult;
import io.meeds.analytics.model.chart.PercentageChartValue;
import io.meeds.analytics.model.chart.TableColumnResult;
import io.meeds.analytics.model.filter.AnalyticsFilter;
import io.meeds.analytics.model.filter.AnalyticsPercentageFilter;
import io.meeds.analytics.model.filter.AnalyticsPeriod;
import io.meeds.analytics.model.filter.AnalyticsPeriodType;
import io.meeds.analytics.model.filter.AnalyticsTableFilter;
import io.meeds.analytics.model.filter.aggregation.AnalyticsAggregationType;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilter;

public interface AnalyticsService {

  /**
   * The most values {@code retrieveFieldValues} answers, whatever limit is
   * asked. The settings suggester asks again with a limit grown by twenty
   * while the term typed matches fewer than twenty of the values it holds,
   * until an answer holds fewer values than asked: on a field with more
   * distinct values than this bound, the bound ends that re-fetch, and a
   * value beyond the 1000 most frequent can no longer be found by typing.
   */
  int MAX_FIELD_VALUES = 1000;

  /**
   * Retrieve analytics chart data
   * 
   * @param filter used search filters and aggregations to compute data
   * @return computed analytics chart data
   */
  ChartDataList computeChartData(AnalyticsFilter filter);

  /**
   * Retrieve analytics percentage chart data
   * 
   * @param filter used search filters and aggregations to compute data
   * @return computed analytics chart data
   */
  PercentageChartResult computePercentageChartData(AnalyticsPercentageFilter filter);

  /**
   * Retrieve analytics table data
   * 
   * @param columnResult existing column result to use for result comptuing
   * @param tableFilter overall configured table filter
   * @param filter used search filters and aggregations to compute data
   * @param period selected {@link AnalyticsPeriod}
   * @param periodType selected {@link AnalyticsPeriodType}
   * @param columnIndex column index in the configured table filter
   * @param isValue whether the filter to compute is for value or threshold
   * @return computed analytics table column data
   */
  TableColumnResult computeTableColumnData(TableColumnResult columnResult,
                                           AnalyticsTableFilter tableFilter,
                                           AnalyticsFilter filter,
                                           AnalyticsPeriod period,
                                           AnalyticsPeriodType periodType,
                                           int columnIndex,
                                           boolean isValue);

  /**
   * Retrieve analytics percentage chart data
   * 
   * @param filter used search filters and aggregations to compute data
   * @param currentPeriod current period of time
   * @param previousPeriod previous period of time to compare with
   * @param hasLimitAggregation whether aggregations has limit aggregation or
   *          not
   * @return {@link PercentageChartValue} containing current and previous values
   *         and thresholds
   */
  PercentageChartValue computePercentageChartData(AnalyticsFilter filter,
                                                  AnalyticsPeriod currentPeriod,
                                                  AnalyticsPeriod previousPeriod,
                                                  boolean hasLimitAggregation);

  /**
   * Retrieve data using search filters
   * 
   * @param searchFilter
   * @return {@link List} of {@link StatisticData}
   */
  List<StatisticData> retrieveData(AnalyticsFilter searchFilter);

  /**
   * Retrieve data using search filters
   * 
   * @param filters Search filters
   * @param offset Search Offset
   * @param limit Search limit results to return
   * @param timeZone dates interpretation timezone
   * @return {@link List} of {@link StatisticData}
   */
  List<StatisticData> retrieveData(List<AnalyticsFieldFilter> filters, long offset, long limit, ZoneId timeZone);

  /**
   * @param forceRefresh whether force refresh from ES or not
   * @return a {@link Set} of ES mapping fields
   */
  Set<StatisticFieldMapping> retrieveMapping(boolean forceRefresh);

  /**
   * Retrieve values of a selected field over every stored sample. No caller
   * uses it today. A caller that answers a request uses
   * {@link #retrieveFieldValues(String, int, List)} with the scope of the
   * requester instead.
   *
   * @param field name of esField
   * @param limit limit of results to retrieve, kept between 1 and
   *          {@link #MAX_FIELD_VALUES}
   * @return {@link List} of field values of type {@link StatisticFieldValue}
   */
  List<StatisticFieldValue> retrieveFieldValues(String field, int limit);

  /**
   * Retrieve values of a selected field over the samples the filters select.
   *
   * @param field name of esField
   * @param limit limit of results to retrieve, kept between 1 and
   *          {@link #MAX_FIELD_VALUES}
   * @param filters conditions every counted sample meets, ANDed; the scope of
   *          the requester for a caller that answers a request
   * @return {@link List} of field values of type {@link StatisticFieldValue}
   */
  List<StatisticFieldValue> retrieveFieldValues(String field, int limit, List<AnalyticsFieldFilter> filters);

  /**
   * Whether a page may write the given parameter as a keyword: true when the
   * field is unknown to the mapping, or when its base mapping and every
   * alternative name of it are mapped keyword or text, on the published
   * mapping view and on the mappings the storage created since it started,
   * which the view may not hold yet. A field a server writer typed otherwise
   * (a long, a boolean, a date, a float) stays closed to pages whatever
   * variant is the latest.
   *
   * @param name the parameter name a page sent
   * @return true when the value may be stored as a keyword under that name
   */
  boolean isKeywordField(String name);

  /**
   * @return the analytics permission expression
   */
  List<String> getAdministratorsPermissions();

  /**
   * @return the {@link List} of permission expression of users that can access
   *         all analytics datas
   */
  List<String> getViewAllPermissions();

  /**
   * @return the {@link List} of permission expression of users that can access
   *         their (and their spaces they are member of) analytics datas
   */
  List<String> getViewPermissions();

  /**
   * @return {@link List} of {@link StatisticWatcher} containing DOM selectors
   *         of elements to watch
   */
  List<StatisticWatcher> getUIWatchers();

  /**
   * @param name corresponding UI watcher name, see StatisticWatcher#getName()
   * @return {@link StatisticWatcher} having switch corresponding name
   */
  StatisticWatcher getUIWatcher(String name);

  /**
   * @param uiWatcher {@link StatisticWatcher} containing DOM selector of
   *          elements to watch
   */
  void addUIWatcher(StatisticWatcher uiWatcher);

  /**
   * @param operations (Optional) {@link List} of collected operations to
   *          consider
   * @param fieldName (Optional) Field Name to filter
   * @param fieldValues (Optional) Field values to filter
   * @param sortBy ignored, kept for compatibility: the samples come newest first
   * @param sortDirection ignored, kept for compatibility: the samples come newest first
   * @param limit limit of results to retrieve
   * @return {@link List} of {@link StatisticData} representing the collected
   *         data, newest first
   */
  default List<StatisticData> getSamples(List<String> operations,
                                         String fieldName,
                                         List<String> fieldValues,
                                         String sortBy,
                                         String sortDirection,
                                         int limit) {
    return getSamples(operations, fieldName, fieldValues, sortBy, sortDirection, limit, false);
  }

  /**
   * @param operations (Optional) {@link List} of collected operations to
   *          consider
   * @param fieldName (Optional) Field Name to filter
   * @param fieldValues (Optional) Field values to filter
   * @param sortBy ignored, kept for compatibility: the samples come newest first
   * @param sortDirection ignored, kept for compatibility: the samples come newest first
   * @param limit limit of results to retrieve
   * @param collaborativeOnly whether to keep the collaborative activities
   *          only, through a filter on
   *          {@link CollaborativeActivityService#FIELD_NAME}
   * @return {@link List} of {@link StatisticData} representing the collected
   *         data, newest first
   */
  List<StatisticData> getSamples(List<String> operations,
                                 String fieldName,
                                 List<String> fieldValues,
                                 String sortBy,
                                 String sortDirection,
                                 int limit,
                                 boolean collaborativeOnly);

  /**
   * @param operations (Optional) {@link List} of collected operations to
   *          consider
   * @param fieldName (Optional) Field Name to filter
   * @param fieldValues (Optional) Field values to filter
   * @param xAggregationField x axis field
   * @param xAggregationType x axis aggregation type: MAX, MIN, SUM, COUNT,
   *          CARDINALITY (COUNT Distinct), TERMS, DATA or HISTOGRAM
   * @param xAggregationSortDirection sort direction: asc or desc
   * @param yAggregationField y axis field
   * @param yAggregationType y axis aggregation type: MAX, MIN, SUM, COUNT,
   *          CARDINALITY (COUNT Distinct), TERMS, DATA or HISTOGRAM
   * @param yAggregationSortDirection sort direction: asc or desc
   * @param limit limit of x Axis results to retrieve
   * @return ChartDataList
   */
  default ChartDataList getChart(List<String> operations, // NOSONAR
                                 String fieldName,
                                 List<String> fieldValues,
                                 String xAggregationField,
                                 AnalyticsAggregationType xAggregationType,
                                 String xAggregationSortDirection,
                                 String yAggregationField,
                                 AnalyticsAggregationType yAggregationType,
                                 String yAggregationSortDirection,
                                 int limit) {
    return getChart(operations,
                    fieldName,
                    fieldValues,
                    xAggregationField,
                    xAggregationType,
                    xAggregationSortDirection,
                    yAggregationField,
                    yAggregationType,
                    yAggregationSortDirection,
                    limit,
                    false);
  }

  /**
   * @param operations (Optional) {@link List} of collected operations to
   *          consider
   * @param fieldName (Optional) Field Name to filter
   * @param fieldValues (Optional) Field values to filter
   * @param xAggregationField x axis field
   * @param xAggregationType x axis aggregation type: MAX, MIN, SUM, COUNT,
   *          CARDINALITY (COUNT Distinct), TERMS, DATA or HISTOGRAM
   * @param xAggregationSortDirection sort direction: asc or desc
   * @param yAggregationField y axis field
   * @param yAggregationType y axis aggregation type: MAX, MIN, SUM, COUNT,
   *          CARDINALITY (COUNT Distinct), TERMS, DATA or HISTOGRAM
   * @param yAggregationSortDirection sort direction: asc or desc
   * @param limit limit of x Axis results to retrieve
   * @param collaborativeOnly whether to keep the collaborative activities
   *          only, through a filter on
   *          {@link CollaborativeActivityService#FIELD_NAME}
   * @return ChartDataList
   */
  ChartDataList getChart(List<String> operations, // NOSONAR
                         String fieldName,
                         List<String> fieldValues,
                         String xAggregationField,
                         AnalyticsAggregationType xAggregationType,
                         String xAggregationSortDirection,
                         String yAggregationField,
                         AnalyticsAggregationType yAggregationType,
                         String yAggregationSortDirection,
                         int limit,
                         boolean collaborativeOnly);

}
