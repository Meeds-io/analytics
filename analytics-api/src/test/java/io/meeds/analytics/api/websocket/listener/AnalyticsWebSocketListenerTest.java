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
package io.meeds.analytics.api.websocket.listener;

import static io.meeds.analytics.api.websocket.AnalyticsWebSocketService.COMETD_CHANNEL;
import static io.meeds.analytics.api.websocket.listener.AnalyticsWebSocketListener.EXO_ANALYTICS_MESSAGE_EVENT;
import static io.meeds.analytics.api.websocket.listener.AnalyticsWebSocketListener.MAX_IDENTIFIER_LENGTH;
import static io.meeds.analytics.api.websocket.listener.AnalyticsWebSocketListener.MAX_PARAMETERS;
import static io.meeds.analytics.api.websocket.listener.AnalyticsWebSocketListener.MAX_PARAMETER_VALUES;
import static io.meeds.analytics.api.websocket.listener.AnalyticsWebSocketListener.MAX_VALUE_LENGTH;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.cometd.bayeux.server.ServerChannel;
import org.cometd.bayeux.server.ServerMessage.Mutable;
import org.cometd.bayeux.server.ServerSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.exoplatform.services.listener.ListenerService;

import io.meeds.analytics.api.websocket.AnalyticsWebSocketService;
import io.meeds.analytics.model.AnalyticsWebSocketMessage;

/**
 * The analytics channel is open to every signed-in page, with its own token:
 * what a message carries is bounded before it is broadcast, and so before it
 * is queued. A message whose identifier, portal URI, parameter name or number
 * of parameters is over its bound is refused whole; a parameter whose value is
 * over its bound is left out and the statistic is still recorded. Each bound
 * is pinned on the value just over it and on the value at it, which is kept,
 * so that a bound can neither be dropped nor tightened unseen.
 */
@ExtendWith(MockitoExtension.class)
class AnalyticsWebSocketListenerTest {

  private static final String         USER  = "john";

  private static final String         TOKEN = "token-of-john";

  @Mock
  private AnalyticsWebSocketService   analyticsWebSocketService;

  @Mock
  private ListenerService             listenerService;

  @Mock
  private ServerSession               session;

  @Mock
  private ServerChannel               channel;

  @Mock
  private Mutable                     serverMessage;

  private AnalyticsWebSocketListener  listener;

  @BeforeEach
  void setUp() {
    listener = new AnalyticsWebSocketListener(analyticsWebSocketService, listenerService);
    when(channel.getId()).thenReturn(COMETD_CHANNEL);
    when(analyticsWebSocketService.getUserToken(USER)).thenReturn(TOKEN);
  }

  @Test
  void aMessageLikeThePageDisplayOneIsBroadcast() {
    Map<String, String> parameters = new LinkedHashMap<>();
    parameters.put("portalName", "dw");
    parameters.put("pageUrl", "/portal/dw/home");
    parameters.put("pageTitle", "Home");
    parameters.put("deviceType", "desktop");

    assertTrue(receive(fields("name", "pageDisplay", "operation", "pageDisplay", "spaceId", "12", "portalUri", "/portal"),
                       parameters));

    AnalyticsWebSocketMessage broadcast = broadcast();
    assertEquals("pageDisplay", broadcast.getName());
    assertEquals(parameters, broadcast.getParameters());
  }

  @Test
  void aMessageWithNoParametersIsBroadcast() {
    assertTrue(receive(fields("operation", "pageDisplay"), null));

    verify(listenerService).broadcast(eq(EXO_ANALYTICS_MESSAGE_EVENT), eq(listener), any(AnalyticsWebSocketMessage.class));
  }

  @Test
  void aMessageWithNullParametersOrANullValueIsBroadcast() {
    String prefix = "{\"userName\":\"" + USER + "\",\"token\":\"" + TOKEN + "\",\"operation\":\"pageDisplay\",";

    assertTrue(receive(prefix + "\"parameters\":null}"));
    assertTrue(receive(prefix + "\"parameters\":{\"title\":null}}"));

    verify(listenerService, times(2)).broadcast(eq(EXO_ANALYTICS_MESSAGE_EVENT), eq(listener), any(AnalyticsWebSocketMessage.class));
  }

  @Test
  void aMessageWithEveryFieldAtItsBoundIsBroadcast() {
    String identifier = "a".repeat(MAX_IDENTIFIER_LENGTH);
    Map<String, String> parameters = new LinkedHashMap<>();
    IntStream.range(0, MAX_PARAMETERS - 1).forEach(index -> parameters.put("parameter" + index, "value"));
    parameters.put(identifier, "v".repeat(MAX_VALUE_LENGTH));

    assertTrue(receive(fields("name", identifier,
                              "module", identifier,
                              "subModule", identifier,
                              "operation", identifier,
                              "spaceId", identifier,
                              "spacePrettyName", identifier,
                              "portalUri", "u".repeat(MAX_VALUE_LENGTH)),
                       parameters));

    assertEquals(parameters, broadcast().getParameters(), "a value at its bound is kept");
  }

  @Test
  void aParameterListAtItsBoundIsBroadcastWithItsValues() {
    Map<String, String> parameters = Map.of("tags", values(MAX_PARAMETER_VALUES));

    assertTrue(receive(fields("operation", "pageDisplay"), parameters));

    assertEquals(parameters, broadcast().getParameters());
  }

  @ParameterizedTest(name = "a parameter whose value is {0} is left out and the statistic is kept")
  @MethodSource("oversizedValues")
  void aParameterValueOverABoundIsLeftOutAndTheStatisticKept(String description, String oversizedValue) {
    Map<String, String> parameters = new LinkedHashMap<>();
    parameters.put("deviceType", "desktop");
    parameters.put("oversized", oversizedValue);
    parameters.put("pageTitle", "Home");

    assertTrue(receive(fields("name", "pageDisplay", "operation", "pageDisplay", "module", "portal"), parameters));

    AnalyticsWebSocketMessage broadcast = broadcast();
    assertEquals("pageDisplay", broadcast.getOperation());
    assertEquals("portal", broadcast.getModule());
    assertEquals(Map.of("deviceType", "desktop", "pageTitle", "Home"),
                 broadcast.getParameters(),
                 "only the over-bound parameter is left out");
  }

  static List<Object[]> oversizedValues() {
    return List.of(new Object[] { "one character over the value bound", "v".repeat(MAX_VALUE_LENGTH + 1) },
                   new Object[] { "a list of one value over the bound", values(MAX_PARAMETER_VALUES + 1) },
                   new Object[] { "rich text over both bounds", "<p>one, two, three</p>".repeat(200) },
                   new Object[] { "of the channel's message size", "v".repeat(1_000_000) });
  }

  @ParameterizedTest(name = "a message whose {0} is over its bound is refused")
  @MethodSource("oversizedMessages")
  void aMessageOverABoundIsRefusedAndNeverBroadcast(String description,
                                                    Map<String, String> fields,
                                                    Map<String, String> parameters) {
    assertFalse(receive(fields, parameters));

    verify(listenerService, never()).broadcast(any(String.class), any(), any());
  }

  static List<Object[]> oversizedMessages() {
    String longIdentifier = "a".repeat(MAX_IDENTIFIER_LENGTH + 1);
    Map<String, String> tooManyParameters = new LinkedHashMap<>();
    IntStream.rangeClosed(0, MAX_PARAMETERS).forEach(index -> tooManyParameters.put("parameter" + index, "value"));
    List<Object[]> cases = new ArrayList<>();
    cases.add(new Object[] { "name", fields("name", longIdentifier), null });
    cases.add(new Object[] { "module", fields("module", longIdentifier), null });
    cases.add(new Object[] { "subModule", fields("subModule", longIdentifier), null });
    cases.add(new Object[] { "operation", fields("operation", longIdentifier), null });
    cases.add(new Object[] { "spaceId", fields("spaceId", longIdentifier), null });
    cases.add(new Object[] { "spacePrettyName", fields("spacePrettyName", longIdentifier), null });
    cases.add(new Object[] { "portalUri", fields("portalUri", "v".repeat(MAX_VALUE_LENGTH + 1)), null });
    cases.add(new Object[] { "parameter name", fields("operation", "pageDisplay"), Map.of(longIdentifier, "value") });
    cases.add(new Object[] { "number of parameters", fields("operation", "pageDisplay"), tooManyParameters });
    // What the channel's own message limit lets through.
    cases.add(new Object[] { "operation of the channel's message size", fields("operation", "o".repeat(1_000_000)), null });
    return cases;
  }

  private AnalyticsWebSocketMessage broadcast() {
    ArgumentCaptor<AnalyticsWebSocketMessage> broadcast = ArgumentCaptor.forClass(AnalyticsWebSocketMessage.class);
    verify(listenerService).broadcast(eq(EXO_ANALYTICS_MESSAGE_EVENT), eq(listener), broadcast.capture());
    return broadcast.getValue();
  }

  private boolean receive(Map<String, String> fields, Map<String, String> parameters) {
    return receive(json(fields, parameters));
  }

  private boolean receive(String json) {
    when(serverMessage.getData()).thenReturn(json);
    return listener.onMessage(session, channel, serverMessage);
  }

  private static Map<String, String> fields(String... namesAndValues) {
    Map<String, String> fields = new LinkedHashMap<>();
    for (int index = 0; index < namesAndValues.length; index += 2) {
      fields.put(namesAndValues[index], namesAndValues[index + 1]);
    }
    return fields;
  }

  private static String values(int count) {
    return String.join(",", IntStream.range(0, count).mapToObj(index -> "value" + index).toList());
  }

  private static String json(Map<String, String> fields, Map<String, String> parameters) {
    StringBuilder json = new StringBuilder("{\"userName\":\"").append(USER).append("\",\"token\":\"").append(TOKEN).append("\"");
    fields.forEach((name, value) -> json.append(",\"").append(name).append("\":\"").append(value).append("\""));
    if (parameters != null) {
      json.append(",\"parameters\":{");
      json.append(String.join(",", parameters.entrySet()
                                             .stream()
                                             .map(parameter -> "\"" + parameter.getKey() + "\":\"" + parameter.getValue() + "\"")
                                             .toList()));
      json.append("}");
    }
    return json.append("}").toString();
  }

}
