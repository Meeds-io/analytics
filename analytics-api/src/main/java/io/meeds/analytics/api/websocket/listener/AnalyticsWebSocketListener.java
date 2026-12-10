/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2024 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package io.meeds.analytics.api.websocket.listener;

import static io.meeds.analytics.api.websocket.AnalyticsWebSocketService.COMETD_CHANNEL;

import java.util.HashMap;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.cometd.bayeux.server.ServerChannel;
import org.cometd.bayeux.server.ServerChannel.MessageListener;
import org.cometd.bayeux.server.ServerMessage.Mutable;
import org.cometd.bayeux.server.ServerSession;

import org.exoplatform.services.listener.ListenerService;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;

import io.meeds.analytics.api.websocket.AnalyticsWebSocketService;
import io.meeds.analytics.model.AnalyticsWebSocketMessage;
import io.meeds.analytics.utils.AnalyticsUtils;

/**
 * Receives what a page sends on the analytics channel. A page is a trust
 * boundary: after its token is checked, what it sends is bounded before it is
 * broadcast. A message whose identifiers, portal URI, parameter names or
 * number of parameters are over the bounds below is refused whole. A
 * parameter whose value is over the value bound, or lists more values than
 * the bound allows, is left out of the message, which is still broadcast.
 * Neither case logs a parameter value.
 */
public class AnalyticsWebSocketListener implements MessageListener {

  public static final String        EXO_ANALYTICS_MESSAGE_EVENT = "analytics.websocket.messageReceived";

  /**
   * Longest accepted name, module, sub-module, operation, space id and space
   * pretty name of a message, and name of one of its parameters.
   */
  public static final int           MAX_IDENTIFIER_LENGTH       = 256;

  /**
   * Longest accepted portal URI of a message, which is refused when longer,
   * and longest kept value of a parameter, which is left out when longer.
   */
  public static final int           MAX_VALUE_LENGTH            = 2048;

  /**
   * Most parameters accepted in a message, which is refused when it has more.
   */
  public static final int           MAX_PARAMETERS              = 32;

  /**
   * Most comma-separated values kept in one parameter, which is left out when
   * it lists more: each value is stored on its own.
   */
  public static final int           MAX_PARAMETER_VALUES        = 32;

  private static final int          MAX_LOGGED_NAME_LENGTH      = 64;

  private static final Log          LOG                         = ExoLogger.getLogger(AnalyticsWebSocketListener.class);

  private AnalyticsWebSocketService analyticsWebSocketService;

  private ListenerService           listenerService;

  public AnalyticsWebSocketListener(AnalyticsWebSocketService analyticsWebSocketService, ListenerService listenerService) {
    this.analyticsWebSocketService = analyticsWebSocketService;
    this.listenerService = listenerService;
  }

  @Override
  public boolean onMessage(ServerSession from, ServerChannel channel, Mutable message) {
    try {
      if (message == null || message.getData() == null) {
        LOG.warn("Empty analytics WebSocket message is received");
        return false;
      }
      if (from == null) {
        LOG.warn("Empty analytics WebSocket session is received");
        return false;
      }
      if (channel == null || !StringUtils.equals(channel.getId(), COMETD_CHANNEL)) {
        LOG.warn("Empty WebSocket channel received");
        return false;
      }
      if (!StringUtils.equals(channel.getId(), COMETD_CHANNEL)) {
        LOG.debug("Not Analytics WebSocket channel");
        return false;
      }

      Object data = message.getData();
      AnalyticsWebSocketMessage wsMessage = AnalyticsUtils.fromJsonString(data.toString(), AnalyticsWebSocketMessage.class);
      if (StringUtils.isBlank(wsMessage.getUserName())) {
        LOG.warn("Empty WebSocket username received");
        return false;
      }
      if (StringUtils.isBlank(wsMessage.getToken())) {
        LOG.warn("Empty WebSocket user token received");
        return false;
      }
      String userToken = analyticsWebSocketService.getUserToken(wsMessage.getUserName());
      if (!StringUtils.equals(userToken, wsMessage.getToken())) {
        LOG.warn("Wrong WebSocket token received for user {}", wsMessage.getUserName());
        return false;
      }
      String oversizedField = getOversizedField(wsMessage);
      if (oversizedField != null) {
        LOG.debug("Analytics WebSocket message of user {} refused: {} is over the accepted size",
                  wsMessage.getUserName(),
                  oversizedField);
        return false;
      }
      dropOversizedParameterValues(wsMessage);

      listenerService.broadcast(EXO_ANALYTICS_MESSAGE_EVENT, this, wsMessage);
      return true;
    } catch (Exception e) {
      if (LOG.isDebugEnabled()) {
        LOG.warn("Error when parsing analytics ws message", e);
      } else {
        LOG.warn("Error when parsing analytics ws message: {}", e.getMessage());
      }
      return false;
    }
  }

  /**
   * @param  wsMessage a message whose user and token are checked
   * @return           the description of the first identifier, portal URI,
   *                   parameter name or parameter count of the message that
   *                   is over its bound, never carrying a value of the page,
   *                   or null when every one is within its bound
   */
  private String getOversizedField(AnalyticsWebSocketMessage wsMessage) {
    String oversizedField = null;
    if (isOver(wsMessage.getName(), MAX_IDENTIFIER_LENGTH)) {
      oversizedField = "name";
    } else if (isOver(wsMessage.getModule(), MAX_IDENTIFIER_LENGTH)) {
      oversizedField = "module";
    } else if (isOver(wsMessage.getSubModule(), MAX_IDENTIFIER_LENGTH)) {
      oversizedField = "subModule";
    } else if (isOver(wsMessage.getOperation(), MAX_IDENTIFIER_LENGTH)) {
      oversizedField = "operation";
    } else if (isOver(wsMessage.getSpaceId(), MAX_IDENTIFIER_LENGTH)) {
      oversizedField = "spaceId";
    } else if (isOver(wsMessage.getSpacePrettyName(), MAX_IDENTIFIER_LENGTH)) {
      oversizedField = "spacePrettyName";
    } else if (isOver(wsMessage.getPortalUri(), MAX_VALUE_LENGTH)) {
      oversizedField = "portalUri";
    } else if (wsMessage.getParameters() != null) {
      oversizedField = getOversizedParameter(wsMessage.getParameters());
    }
    return oversizedField;
  }

  private String getOversizedParameter(Map<String, String> parameters) {
    if (parameters.size() > MAX_PARAMETERS) {
      return "the number of parameters";
    }
    for (String parameterName : parameters.keySet()) {
      if (isOver(parameterName, MAX_IDENTIFIER_LENGTH)) {
        return "a parameter name";
      }
    }
    return null;
  }

  private void dropOversizedParameterValues(AnalyticsWebSocketMessage wsMessage) {
    if (wsMessage.getParameters() == null) {
      return;
    }
    Map<String, String> parameters = new HashMap<>(wsMessage.getParameters());
    parameters.entrySet().removeIf(parameter -> {
      String value = parameter.getValue();
      boolean oversized = isOver(value, MAX_VALUE_LENGTH)
                          || StringUtils.countMatches(value, AnalyticsUtils.VALUES_SEPARATOR) >= MAX_PARAMETER_VALUES;
      if (oversized) {
        LOG.debug("Parameter '{}' of the analytics WebSocket message of user {} left out: its value is over the accepted size",
                  StringUtils.abbreviate(parameter.getKey(), MAX_LOGGED_NAME_LENGTH),
                  wsMessage.getUserName());
      }
      return oversized;
    });
    wsMessage.setParameters(parameters);
  }

  private boolean isOver(String value, int maxLength) {
    return StringUtils.length(value) > maxLength;
  }
}
