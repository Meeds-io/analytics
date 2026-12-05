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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.List;

import javax.portlet.PortletException;
import javax.portlet.PortletRequest;
import javax.portlet.PortletSession;
import javax.portlet.ResourceRequest;
import javax.portlet.ResourceResponse;

import org.json.JSONArray;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.exoplatform.services.security.ConversationState;
import org.exoplatform.services.security.Identity;
import org.exoplatform.services.security.MembershipEntry;
import org.exoplatform.social.core.space.SpaceUtils;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.model.StatisticFieldValue;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilter;
import io.meeds.analytics.model.filter.search.AnalyticsFieldFilterType;

/**
 * The values of a field are the content of the stored samples: the resource
 * that lists them answers the holder of the right to modify the chart
 * settings only, over the samples that right covers. The right and the scope
 * are the portlet's own ({@code canModifySettings}, {@code getSearchScope}),
 * resolved from the caller's memberships and the permission lists the
 * service publishes, never stubbed, because the whole index is one wrong
 * answer of those two away.
 */
class AnalyticsFieldValuesAccessTest {

  private static final String      FIELD      = "aiToolOutput";

  private static final String      USER       = "john";

  private static final String      ANALYTICS  = "/platform/analytics";

  private static final String      VIEW_ALL   = "/platform/administrators";

  private static final String      MEMBERS    = "/platform/users";

  private static final String      EXTERNALS  = "/platform/externals";

  private AnalyticsService         analyticsService;

  private SpaceService             spaceService;

  private Space                    space;

  private MockedStatic<SpaceUtils> spaceUtils;

  @BeforeEach
  void setUp() {
    analyticsService = mock(AnalyticsService.class);
    when(analyticsService.getAdministratorsPermissions()).thenReturn(List.of("*:" + ANALYTICS));
    when(analyticsService.getViewAllPermissions()).thenReturn(List.of("*:" + VIEW_ALL));
    when(analyticsService.getViewPermissions()).thenReturn(List.of("*:" + MEMBERS));
    when(analyticsService.retrieveFieldValues(anyString(), anyInt(), anyList())).thenReturn(List.of());
    spaceService = mock(SpaceService.class);
    when(spaceService.canViewSpace(any(Space.class), anyString())).thenReturn(true);
    space = new Space();
    space.setId("5");
    spaceUtils = mockStatic(SpaceUtils.class);
    onSpacePage(space);
  }

  @AfterEach
  void tearDown() {
    spaceUtils.close();
    ConversationState.setCurrent(null);
  }

  @Test
  void anAnonymousVisitorIsRefusedAndNothingIsRead() throws IOException {
    ConversationState.setCurrent(null);
    StringWriter answer = new StringWriter();

    assertThrows(PortletException.class, () -> serve(FIELD, "1000", answer, null));

    assertNothingRead(answer);
  }

  @Test
  void aMemberWhoDoesNotManageTheSpaceIsRefusedAndNothingIsRead() throws IOException {
    signIn(MEMBERS);
    when(spaceService.canManageSpaceLayout(space, USER)).thenReturn(false);
    StringWriter answer = new StringWriter();

    assertThrows(PortletException.class, () -> serve(FIELD, "1000", answer, null));

    assertNothingRead(answer);
  }

  @Test
  void aViewAllMemberWhoDoesNotManageTheSpaceIsRefusedAndNothingIsRead() throws IOException {
    signIn(MEMBERS, VIEW_ALL);
    when(spaceService.canManageSpaceLayout(space, USER)).thenReturn(false);
    StringWriter answer = new StringWriter();

    assertThrows(PortletException.class, () -> serve(FIELD, "1000", answer, null));

    assertNothingRead(answer);
  }

  @Test
  void aMemberOnAPageWithNoSpaceIsRefusedAndNothingIsRead() throws IOException {
    signIn(MEMBERS, VIEW_ALL);
    onSpacePage(null);
    StringWriter answer = new StringWriter();

    assertThrows(PortletException.class, () -> serve(FIELD, "1000", answer, null));

    assertNothingRead(answer);
  }

  @Test
  void aSpaceManagerOutsideTheViewPermissionIsRefusedAndNothingIsRead() throws IOException {
    signIn(EXTERNALS);
    when(spaceService.canManageSpaceLayout(space, USER)).thenReturn(true);
    StringWriter answer = new StringWriter();

    assertThrows(PortletException.class, () -> serve(FIELD, "1000", answer, null));

    assertNothingRead(answer);
  }

  /**
   * Not reachable through {@code canModifySettings}, which grants a caller who
   * is no administrator on a space page only: the guard in front of the scope
   * is pinned on its own, so that the day that right changes, the whole index
   * does not follow.
   */
  @Test
  void aCallerWhoIsNoAdministratorAndHasNoContextSpaceIsRefusedWhateverTheRight() throws IOException {
    signIn(MEMBERS, VIEW_ALL);
    onSpacePage(null);
    StringWriter answer = new StringWriter();

    assertThrows(PortletException.class, () -> serve(FIELD, "1000", answer, true));

    assertNothingRead(answer);
  }

  @Test
  void anAnalyticsAdministratorReadsTheValuesOfTheWholeIndex() throws PortletException, IOException {
    signIn(MEMBERS, ANALYTICS);
    when(analyticsService.retrieveFieldValues(eq("module"), eq(20), anyList())).thenReturn(List.of(new StatisticFieldValue("social",
                                                                                                                          3)));
    StringWriter answer = new StringWriter();

    serve("module", "20", answer, null);

    ArgumentCaptor<List<AnalyticsFieldFilter>> filters = filtersCaptor();
    verify(analyticsService).retrieveFieldValues(eq("module"), eq(20), filters.capture());
    assertTrue(filters.getValue().isEmpty(), "the administrators' scope is the whole index: " + filters.getValue());
    JSONArray values = new JSONArray(answer.toString());
    assertEquals(1, values.length());
    assertEquals("social", values.getJSONObject(0).getString("value"));
  }

  @Test
  void anAnalyticsAdministratorReadsTheWholeIndexOnAPageWithNoSpaceToo() throws PortletException, IOException {
    signIn(MEMBERS, ANALYTICS);
    onSpacePage(null);

    serve(FIELD, "20", new StringWriter(), null);

    ArgumentCaptor<List<AnalyticsFieldFilter>> filters = filtersCaptor();
    verify(analyticsService).retrieveFieldValues(eq(FIELD), eq(20), filters.capture());
    assertTrue(filters.getValue().isEmpty(), filters.getValue().toString());
  }

  @Test
  void aSpaceManagerReadsOnlyTheValuesOfTheSpace() throws PortletException, IOException {
    signIn(MEMBERS);
    when(spaceService.canManageSpaceLayout(space, USER)).thenReturn(true);

    serve(FIELD, "1000", new StringWriter(), null);

    assertCountedOverTheSpaceOnly();
  }

  /**
   * The view-all permission answers a global scope to its members whatever the
   * page: it does not widen what the space manager's right covers.
   */
  @Test
  void aViewAllMemberWhoManagesTheSpaceReadsOnlyTheValuesOfTheSpace() throws PortletException, IOException {
    signIn(MEMBERS, VIEW_ALL);
    when(spaceService.canManageSpaceLayout(space, USER)).thenReturn(true);

    serve(FIELD, "1000", new StringWriter(), null);

    assertCountedOverTheSpaceOnly();
  }

  @Test
  void anAdministratorOfTheAnalyticsWhoIsAlsoViewAllReadsTheWholeIndex() throws PortletException, IOException {
    signIn(MEMBERS, VIEW_ALL, ANALYTICS);

    serve(FIELD, "1000", new StringWriter(), null);

    ArgumentCaptor<List<AnalyticsFieldFilter>> filters = filtersCaptor();
    verify(analyticsService).retrieveFieldValues(eq(FIELD), eq(1000), filters.capture());
    assertTrue(filters.getValue().isEmpty(), filters.getValue().toString());
  }

  @Test
  void anAnalyticsAdministratorGetsAnEmptyAnswerWithoutAFieldAndReadsNothing() throws PortletException, IOException {
    signIn(MEMBERS, ANALYTICS);
    StringWriter answer = new StringWriter();

    serve(" ", null, answer, null);

    assertEquals("[]", answer.toString());
    verify(analyticsService, never()).retrieveFieldValues(anyString(), anyInt(), anyList());
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = { " ", "abc", "1e3", "2.5", "99999999999" })
  void aLimitThatIsNotAnIntegerFallsBackToTheDefaultInsteadOfFailing(String limit) throws PortletException, IOException {
    signIn(MEMBERS, ANALYTICS);

    serve(FIELD, limit, new StringWriter(), null);

    verify(analyticsService).retrieveFieldValues(eq(FIELD), eq(10), anyList());
  }

  @Test
  void aLimitThatIsAnIntegerIsKept() throws PortletException, IOException {
    signIn(MEMBERS, ANALYTICS);

    serve(FIELD, "37", new StringWriter(), null);

    verify(analyticsService).retrieveFieldValues(eq(FIELD), eq(37), anyList());
  }

  private void assertCountedOverTheSpaceOnly() {
    ArgumentCaptor<List<AnalyticsFieldFilter>> filters = filtersCaptor();
    verify(analyticsService).retrieveFieldValues(eq(FIELD), eq(1000), filters.capture());
    assertEquals(1, filters.getValue().size(), filters.getValue().toString());
    AnalyticsFieldFilter scope = filters.getValue().getFirst();
    assertEquals("spaceId", scope.getField());
    assertEquals(AnalyticsFieldFilterType.EQUAL, scope.getType());
    assertEquals("5", scope.getValueString(), "the values are counted over the space's own samples only");
  }

  private void assertNothingRead(StringWriter answer) {
    verify(analyticsService, never()).retrieveFieldValues(nullable(String.class), anyInt(), nullable(List.class));
    verify(analyticsService, never()).retrieveFieldValues(nullable(String.class), anyInt());
    assertEquals("", answer.toString());
  }

  private void serve(String field, String limit, StringWriter answer, Boolean canModifySettings) throws PortletException,
                                                                                                    IOException {
    ResourceRequest request = mock(ResourceRequest.class);
    when(request.getParameter("operation")).thenReturn("GET_FIELD_VALUES");
    when(request.getParameter("field")).thenReturn(field);
    when(request.getParameter("limit")).thenReturn(limit);
    when(request.getPortletSession()).thenReturn(mock(PortletSession.class));
    ResourceResponse response = mock(ResourceResponse.class);
    when(response.getWriter()).thenReturn(new PrintWriter(answer, true));

    new PortletUnderTest(analyticsService, spaceService, canModifySettings).serveResource(request, response);
  }

  private void onSpacePage(Space contextSpace) {
    spaceUtils.when(SpaceUtils::getSpaceByContext).thenReturn(contextSpace);
  }

  private static void signIn(String... groups) {
    List<MembershipEntry> memberships = Arrays.stream(groups).map(group -> new MembershipEntry(group, "member")).toList();
    ConversationState.setCurrent(new ConversationState(new Identity(USER, memberships)));
  }

  @SuppressWarnings("unchecked")
  private static ArgumentCaptor<List<AnalyticsFieldFilter>> filtersCaptor() {
    return ArgumentCaptor.forClass(List.class);
  }

  /**
   * The smallest portlet: the resource under test is final in the base class,
   * and the right and the scope are the base class's own unless a test forces
   * the right.
   */
  private static final class PortletUnderTest extends AbstractAnalyticsPortlet<Object> {

    private final AnalyticsService analyticsService;

    private final SpaceService     spaceService;

    private final Boolean          forcedRight;

    PortletUnderTest(AnalyticsService analyticsService, SpaceService spaceService, Boolean forcedRight) {
      this.analyticsService = analyticsService;
      this.spaceService = spaceService;
      this.forcedRight = forcedRight;
    }

    @Override
    protected AnalyticsService getAnalyticsService() {
      return analyticsService;
    }

    @Override
    protected SpaceService getSpaceService() {
      return spaceService;
    }

    @Override
    protected boolean canModifySettings(PortletRequest request) {
      return forcedRight == null ? super.canModifySettings(request) : forcedRight;
    }

    @Override
    protected String getViewPagePath() {
      return null;
    }

    @Override
    protected Class<Object> getFilterClass() {
      return Object.class;
    }

    @Override
    protected void readSettings(ResourceRequest request, ResourceResponse response) {
      // not under test
    }

    @Override
    protected void readData(ResourceRequest request, ResourceResponse response) {
      // not under test
    }
  }

}
