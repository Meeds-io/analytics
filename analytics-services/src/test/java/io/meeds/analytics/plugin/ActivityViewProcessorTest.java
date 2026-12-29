/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2026 Meeds Association contact@meeds.io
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
package io.meeds.analytics.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.social.common.ObjectAlreadyExistsException;
import org.exoplatform.social.core.activity.model.ExoSocialActivity;
import org.exoplatform.social.core.activity.model.ExoSocialActivityImpl;
import org.exoplatform.social.core.manager.ActivityManager;
import org.exoplatform.social.core.storage.cache.CachedActivityStorage;
import org.exoplatform.social.metadata.MetadataService;
import org.exoplatform.social.metadata.model.MetadataItem;
import org.exoplatform.social.metadata.model.MetadataKey;
import org.exoplatform.social.metadata.model.MetadataObject;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.model.chart.ChartAggregationLabel;
import io.meeds.analytics.model.chart.ChartAggregationValue;
import io.meeds.analytics.model.chart.ChartDataList;
import io.meeds.analytics.model.filter.AnalyticsFilter;

@ExtendWith(MockitoExtension.class)
class ActivityViewProcessorTest {

  private static final String   ACTIVITY_ID       = "100";

  private static final long     AUTHOR_ID         = 1l;

  private static final String   ARTICLE_TYPE      = "news";

  private static final String   ARTICLE_ID        = "12";

  // Priorities of the processors around this one, declared by other addons
  private static final int      CONTENT_PRIORITY  = 30;

  private static final int      METADATA_PRIORITY = 60;

  @Mock
  private MetadataService       metadataService;

  @Mock
  private ActivityManager       activityManager;

  @Mock
  private AnalyticsService      analyticsService;

  @Mock
  private CachedActivityStorage activityStorage;

  @InjectMocks
  private ActivityViewProcessor processor;

  @BeforeEach
  void setUp() {
    processor.init();
  }

  @Test
  void alreadyViewerWritesNothing() throws Exception {
    storedViewers(article(), "[\"5\",\"7\"]");

    processor.addActivityViewer(ACTIVITY_ID, 7l);

    assertNothingWritten();
  }

  @Test
  void alreadyViewerStoredAsNumberWritesNothing() throws Exception {
    storedViewers(article(), "[5,7]");

    processor.addActivityViewer(ACTIVITY_ID, 7l);

    assertNothingWritten();
  }

  @Test
  void authorWritesNothing() throws Exception {
    post();

    processor.addActivityViewer(ACTIVITY_ID, AUTHOR_ID);

    assertNothingWritten();
  }

  @Test
  void authorOfAPostWithViewersWritesNothing() throws Exception {
    MetadataObject articleObject = article().getMetadataObject();
    lenient().when(metadataService.getMetadataItemsByMetadataAndObject(any(MetadataKey.class), eq(articleObject)))
             .thenReturn(List.of(viewersItem("[\"5\"]")));

    processor.addActivityViewer(ACTIVITY_ID, AUTHOR_ID);

    assertNothingWritten();
  }

  @Test
  void firstViewerIsCreatedWithoutBroadcast() throws Exception {
    ExoSocialActivity activity = article();

    processor.addActivityViewer(ACTIVITY_ID, 7l);

    assertEquals("[\"7\"]", createdViewers(activity.getMetadataObject()));
    verify(metadataService, never()).createMetadataItem(any(MetadataObject.class), any(MetadataKey.class), any());
    assertEvictedByArticle();
    InOrder order = inOrder(metadataService, activityStorage);
    order.verify(metadataService).createMetadataItem(any(MetadataObject.class), any(MetadataKey.class), any(), eq(false));
    order.verify(activityStorage).clearActivityByMetadataObject(ARTICLE_TYPE, ARTICLE_ID);
  }

  @Test
  void newViewerIsAppendedWithoutBroadcast() {
    MetadataItem item = storedViewers(article(), "[\"6\",\"5\"]");

    processor.addActivityViewer(ACTIVITY_ID, 7l);

    assertEquals("[\"6\",\"5\",\"7\"]", item.getProperties().get("viewerIds"));
    verify(metadataService, never()).updateMetadataItem(any(MetadataItem.class), anyLong());
    assertEvictedByArticle();
    InOrder order = inOrder(metadataService, activityStorage);
    order.verify(metadataService).updateMetadataItem(item, AUTHOR_ID, false);
    order.verify(activityStorage).clearActivityByMetadataObject(ARTICLE_TYPE, ARTICLE_ID);
  }

  @Test
  void idStoredAsNumberAndStringIsWrittenOnce() {
    MetadataItem item = storedViewers(article(), "[5,\"5\",6]");

    processor.addActivityViewer(ACTIVITY_ID, 7l);

    assertEquals("[\"5\",\"6\",\"7\"]", item.getProperties().get("viewerIds"));
  }

  @Test
  void plainPostIsEvictedByItsObject() {
    post();

    processor.addActivityViewer(ACTIVITY_ID, 7l);

    verify(activityStorage).clearActivityByMetadataObject("activity", ACTIVITY_ID);
    verify(activityStorage, never()).clearActivityCached(anyString());
  }

  @Test
  void commentIsIgnored() {
    ExoSocialActivity comment = post();
    comment.isComment(true);

    processor.addActivityViewer(ACTIVITY_ID, 7l);
    processor.processActivity(comment);

    verifyNoInteractions(metadataService, analyticsService, activityStorage);
  }

  @Test
  void unreadableListFailsWithoutWriting() throws Exception {
    storedViewers(article(), "not json");

    assertThrows(Exception.class, () -> processor.addActivityViewer(ACTIVITY_ID, 7l));

    assertNothingWritten();
  }

  @Test
  void backfillIsStoredOnTheArticleBeforeTheMetadataLoading() throws Exception {
    ExoSocialActivity activity = post();
    analyticsViewers("5", String.valueOf(AUTHOR_ID));
    List<MetadataObject> stored = new ArrayList<>();
    when(metadataService.createMetadataItem(any(MetadataObject.class), any(MetadataKey.class), any(), anyBoolean()))
        .thenAnswer(invocation -> {
          stored.add(invocation.getArgument(0));
          return null;
        });
    List<MetadataObject> loaded = new ArrayList<>();

    readActivity(activity, () -> loaded.addAll(stored));

    MetadataObject articleObject = new MetadataObject(ARTICLE_TYPE, ARTICLE_ID, null, 0);
    assertEquals("[\"5\"]", createdViewers(articleObject));
    assertEquals(List.of(articleObject), loaded);
  }

  @Test
  void firstListFromAnalyticsEvictsOnce() throws Exception {
    ExoSocialActivity activity = article();
    analyticsViewers("5");

    processor.processActivity(activity);

    assertEvictedByArticle();
    InOrder order = inOrder(metadataService, activityStorage);
    order.verify(metadataService)
         .createMetadataItem(eq(activity.getMetadataObject()), any(MetadataKey.class), any(), eq(false));
    order.verify(activityStorage).clearActivityByMetadataObject(ARTICLE_TYPE, ARTICLE_ID);
  }

  @Test
  void noViewerFromAnalyticsWritesAndEvictsNothing() throws Exception {
    ExoSocialActivity activity = article();
    analyticsViewers(String.valueOf(AUTHOR_ID));

    processor.processActivity(activity);

    assertNothingWritten();
  }

  @Test
  @SuppressWarnings("removal") // the exception type MetadataService still declares
  void listStoredMeanwhileEvictsNothing() throws Exception {
    ExoSocialActivity activity = article();
    analyticsViewers("5");
    when(metadataService.createMetadataItem(any(MetadataObject.class), any(MetadataKey.class), any(), anyBoolean()))
        .thenThrow(new ObjectAlreadyExistsException(null));

    processor.processActivity(activity);

    verifyNoInteractions(activityStorage);
  }

  @Test
  void listAlreadyOnTheArticleIsFoundWithoutAnalyticsQuery() throws Exception {
    ExoSocialActivity activity = post();
    lenient().when(metadataService.getMetadataItemsByMetadataAndObject(any(MetadataKey.class),
                                                                       eq(new MetadataObject(ARTICLE_TYPE, ARTICLE_ID, null, 0))))
             .thenReturn(List.of(new MetadataItem()));
    lenient().when(analyticsService.computeChartData(any(AnalyticsFilter.class))).thenReturn(new ChartDataList("en"));

    readActivity(activity, () -> {
    });

    verifyNoInteractions(analyticsService);
    assertNothingWritten();
  }

  /**
   * Runs, in the order of their priorities, this processor with one that sets
   * the article as the object of the post and one that loads its metadata
   */
  private void readActivity(ExoSocialActivity activity, Runnable metadataLoading) {
    Map<Integer, Runnable> processors = new TreeMap<>();
    processors.put(processor.getPriority(), () -> processor.processActivity(activity));
    processors.put(CONTENT_PRIORITY, () -> {
      activity.setMetadataObjectType(ARTICLE_TYPE);
      activity.setMetadataObjectId(ARTICLE_ID);
    });
    processors.put(METADATA_PRIORITY, metadataLoading);
    processors.values().forEach(Runnable::run);
  }

  private void analyticsViewers(String... viewerIds) {
    ChartDataList chartData = new ChartDataList("en");
    List<ChartAggregationValue> values = Arrays.stream(viewerIds)
                                               .map(viewerId -> new ChartAggregationValue(null, viewerId, null))
                                               .toList();
    chartData.getAggregationLabels().add(new ChartAggregationLabel(values, viewerIds[0], "en"));
    when(analyticsService.computeChartData(any(AnalyticsFilter.class))).thenReturn(chartData);
  }

  private ExoSocialActivity post() {
    ExoSocialActivity activity = new ExoSocialActivityImpl();
    activity.setId(ACTIVITY_ID);
    activity.setUserId(String.valueOf(AUTHOR_ID));
    lenient().when(activityManager.getActivity(ACTIVITY_ID)).thenReturn(activity);
    return activity;
  }

  private ExoSocialActivity article() {
    ExoSocialActivity activity = post();
    activity.setMetadataObjectType(ARTICLE_TYPE);
    activity.setMetadataObjectId(ARTICLE_ID);
    return activity;
  }

  private MetadataItem storedViewers(ExoSocialActivity activity, String viewerIds) {
    MetadataItem item = viewersItem(viewerIds);
    when(metadataService.getMetadataItemsByMetadataAndObject(any(MetadataKey.class),
                                                             eq(activity.getMetadataObject()))).thenReturn(List.of(item));
    return item;
  }

  private MetadataItem viewersItem(String viewerIds) {
    MetadataItem item = new MetadataItem();
    item.setProperties(new HashMap<>(Map.of("viewerIds", viewerIds)));
    return item;
  }

  @SuppressWarnings("unchecked")
  private String createdViewers(MetadataObject object) throws Exception {
    ArgumentCaptor<Map<String, String>> properties = ArgumentCaptor.forClass(Map.class);
    verify(metadataService).createMetadataItem(eq(object), any(MetadataKey.class), properties.capture(), eq(false));
    return properties.getValue().get("viewerIds");
  }

  private void assertEvictedByArticle() {
    verify(activityStorage).clearActivityByMetadataObject(ARTICLE_TYPE, ARTICLE_ID);
    verify(activityStorage, never()).clearActivityCached(anyString());
  }

  private void assertNothingWritten() throws Exception {
    verify(metadataService, never()).createMetadataItem(nullable(MetadataObject.class), nullable(MetadataKey.class), any());
    verify(metadataService, never()).createMetadataItem(nullable(MetadataObject.class),
                                                        nullable(MetadataKey.class),
                                                        any(),
                                                        anyBoolean());
    verify(metadataService, never()).updateMetadataItem(nullable(MetadataItem.class), anyLong());
    verify(metadataService, never()).updateMetadataItem(nullable(MetadataItem.class), anyLong(), anyBoolean());
    verifyNoInteractions(activityStorage);
  }

}
