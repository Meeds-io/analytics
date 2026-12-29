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
package io.meeds.analytics.elasticsearch.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;

import org.apache.hc.client5.http.classic.HttpClient;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import org.exoplatform.commons.api.settings.SettingService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * The number of connections of the client the statistics are searched and
 * written with, as the Spring context builds it from the settings.
 */
class ElasticsearchConfigurationTest {

  private static final String           PLATFORM_PROPERTY  = "exo.es.search.http.connections.max";

  private static final String           ANALYTICS_PROPERTY = "analytics.es.http.connections.max";

  private final ListAppender<ILoggingEvent> logs           = new ListAppender<>();

  private String                        platformValue;

  @BeforeEach
  void setUp() {
    platformValue = System.clearProperty(PLATFORM_PROPERTY);
    logs.start();
    logger().addAppender(logs);
  }

  @AfterEach
  void tearDown() {
    logger().detachAppender(logs);
    if (platformValue == null) {
      System.clearProperty(PLATFORM_PROPERTY);
    } else {
      System.setProperty(PLATFORM_PROPERTY, platformValue);
    }
  }

  @Test
  void theClientHoldsOneHundredConnectionsWhenNothingIsSet() {
    assertConnections(100, Map.of());
    assertEquals(List.of(), warnings());
  }

  @Test
  void thePlatformSearchSettingIsTheFallback() {
    System.setProperty(PLATFORM_PROPERTY, "30");

    assertConnections(30, Map.of());
  }

  @Test
  void theAnalyticsSettingComesFirst() {
    System.setProperty(PLATFORM_PROPERTY, "30");

    assertConnections(40, Map.of(ANALYTICS_PROPERTY, " 40 "));
    assertEquals(List.of(), warnings());
  }

  @Test
  void aWrongAnalyticsSettingGivesTheDefaultAndOneWarning() {
    System.setProperty(PLATFORM_PROPERTY, "30");

    for (String wrong : List.of("many", "0", "-5", "99999999999")) {
      logs.list.clear();
      assertConnections(100, Map.of(ANALYTICS_PROPERTY, wrong));
      assertEquals(1, warnings().size(), wrong);
    }
  }

  @Test
  void aWrongPlatformSettingGivesTheDefaultAndOneWarning() {
    System.setProperty(PLATFORM_PROPERTY, "0");

    assertConnections(100, Map.of());
    assertEquals(1, warnings().size());
  }

  private void assertConnections(int expected, Map<String, Object> settings) {
    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", settings));
      context.registerBean(SettingService.class, () -> mock(SettingService.class));
      context.register(ElasticsearchConfiguration.class);
      context.refresh();

      HttpClient client = context.getBean("elasticsearchHttpClient", HttpClient.class);
      PoolingHttpClientConnectionManager connectionManager =
                                                           (PoolingHttpClientConnectionManager) ReflectionTestUtils.getField(client,
                                                                                                                             "connManager");
      assertEquals(expected, connectionManager.getDefaultMaxPerRoute(), "Connections per server");
      assertEquals(expected, connectionManager.getMaxTotal(), "Connections in total");
    }
  }

  private List<String> warnings() {
    return logs.list.stream()
                    .filter(event -> event.getLevel() == Level.WARN)
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
  }

  private static Logger logger() {
    return (Logger) LoggerFactory.getLogger(ElasticsearchConfiguration.class);
  }

}
