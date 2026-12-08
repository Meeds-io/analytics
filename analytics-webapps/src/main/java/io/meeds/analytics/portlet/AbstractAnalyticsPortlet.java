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
package io.meeds.analytics.portlet;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.*;

import javax.portlet.*;
import javax.ws.rs.core.MediaType;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.WorkbookUtil;
import org.json.*;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.commons.utils.PropertyManager;
import org.exoplatform.services.log.ExoLogger;
import org.exoplatform.services.log.Log;
import org.exoplatform.services.resources.LocaleConfig;
import org.exoplatform.services.resources.LocaleConfigService;
import org.exoplatform.services.security.*;
import org.exoplatform.social.core.space.SpaceUtils;
import org.exoplatform.social.core.space.model.Space;
import org.exoplatform.social.core.space.spi.SpaceService;
import org.exoplatform.social.webui.Utils;

import io.meeds.analytics.api.service.AnalyticsService;
import io.meeds.analytics.api.service.CollaborativeActivityService;
import io.meeds.analytics.model.StatisticFieldMapping;
import io.meeds.analytics.model.StatisticFieldValue;
import io.meeds.analytics.model.filter.AbstractAnalyticsFilter;
import io.meeds.analytics.model.filter.AnalyticsFilter;
import io.meeds.analytics.model.filter.aggregation.AnalyticsAggregation;
import io.meeds.analytics.utils.AnalyticsUtils;

public abstract class AbstractAnalyticsPortlet<T> extends GenericPortlet {

  private static final Log    LOG                         = ExoLogger.getLogger(AbstractAnalyticsPortlet.class);

  private static final String CAN_MODIFY_CHART_SETTINGS   = "canModifyChartSettings";

  private static final String ANALYTICS_SEARCH_SCOPE      = "analyticsSearchScope";

  private static final String READ_SETTINGS_OPERATION     = "GET_SETTINGS";

  private static final String READ_FILTERS_OPERATION      = "GET_FILTERS";

  private static final String READ_MAPPINGS_OPERATION     = "GET_MAPPINGS";

  private static final String READ_DATA_OPERATION         = "GET_DATA";

  private static final String READ_SAMPLES_OPERATION      = "GET_SAMPLES";

  private static final String READ_FIELD_VALUES_OPERATION = "GET_FIELD_VALUES";

  private static final String FIELD_VALUES_REFUSED_MESSAGE = "Not allowed to access field values";

  private static final int    DEFAULT_FIELD_VALUES_LIMIT  = 10;

  private static final String EXPORT_EXCEL_OPERATION      = "EXPORT_EXCEL";

  /**
   * Both exports write an OOXML workbook (XSSF, ".xlsx"). Declaring the
   * legacy "application/vnd.ms-excel" type of the binary ".xls" format makes
   * Excel greet the download with a "the file format and the extension don't
   * match" warning before opening it.
   */
  protected static final String XLSX_CONTENT_TYPE         =
                                                  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

  private SpaceService        spaceService;

  private AnalyticsService    analyticsService;

  @Override
  public void doView(RenderRequest request, RenderResponse response) throws IOException, PortletException {
    PortletRequestDispatcher dispatcher = getPortletContext().getRequestDispatcher(getViewPagePath());
    dispatcher.forward(request, response);
  }

  @Override
  public final void serveResource(ResourceRequest request, ResourceResponse response) throws PortletException, IOException {
    String operation = request.getParameter("operation");

    if (StringUtils.equals(operation, READ_SETTINGS_OPERATION)) {
      readSettingsReadOnly(request, response);
    } else if (StringUtils.equals(operation, READ_FILTERS_OPERATION)) {
      readSettings(request, response);
    } else if (StringUtils.equals(operation, READ_MAPPINGS_OPERATION)) {
      Set<StatisticFieldMapping> mappings = withVirtualFields(getAnalyticsService().retrieveMapping(false));
      List<JSONObject> objectMappings = mappings.stream().map(JSONObject::new).toList();
      JSONArray jsonArrayResponse = new JSONArray(objectMappings);
      response.setContentType(MediaType.APPLICATION_JSON);
      response.getWriter().write(jsonArrayResponse.toString());
    } else if (StringUtils.equals(operation, READ_SAMPLES_OPERATION)) {
      if (!canModifySettings(request)) {
        throw new PortletException("Not allowed to access samples");
      }
      readSamples(request, response);
    } else if (StringUtils.equals(operation, READ_DATA_OPERATION)) {
      readData(request, response);
    } else if (StringUtils.equals(operation, EXPORT_EXCEL_OPERATION)) {
      exportExcel(request, response);
    } else if (StringUtils.equals(operation, READ_FIELD_VALUES_OPERATION)) {
      readFieldValues(request, response);
    }
    super.serveResource(request, response);
  }

  @Override
  public void processAction(ActionRequest request, ActionResponse response) throws IOException, PortletException {
    if (!canModifySettings(request)) {
      throw new PortletException("User is not allowed to save chart settings");
    }

    PortletPreferences preferences = request.getPreferences();
    Enumeration<String> parameterNames = request.getParameterNames();
    if (parameterNames != null && parameterNames.hasMoreElements()) {
      while (parameterNames.hasMoreElements()) {
        String name = parameterNames.nextElement();
        String paramValue = request.getParameter(name);
        preferences.setValue(name, paramValue);
      }
    }
    preferences.store();
    response.setPortletMode(PortletMode.VIEW);
  }

  /**
   * Resolves a stored title for an export. Since the chart settings drawer
   * stores a multilingual title as a JSON object ({"en":"...","fr":"..."}),
   * the raw value cannot be used as a sheet or file name: the text for the
   * request locale is taken, then the English one, then the first non-blank
   * translation. A plain title is returned unchanged.
   */
  protected static String resolveExportTitle(String title, Locale locale) {
    if (StringUtils.isBlank(title)) {
      return "";
    }
    String trimmed = title.trim();
    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
      return title;
    }
    try {
      JSONObject translations = new JSONObject(trimmed);
      String language = locale == null ? null : locale.getLanguage();
      for (String candidate : new String[] {language, getDefaultLanguage()}) {
        if (candidate != null && StringUtils.isNotBlank(translations.optString(candidate))) {
          return translations.getString(candidate);
        }
      }
      for (String key : translations.keySet()) {
        String value = translations.optString(key);
        if (StringUtils.isNotBlank(value)) {
          return value;
        }
      }
      return "";
    } catch (JSONException e) {
      return title;
    }
  }

  /**
   * The portal's own default language, e.g. what a viewer with no matching
   * translation actually falls back to on screen ({@code resolveTitleTranslation}
   * in the Vue apps uses {@code eXo.env.portal.defaultLanguage} the same way).
   * Falls back to {@code "en"} if the service cannot be resolved, which is
   * also this platform's shipped default.
   */
  private static String getDefaultLanguage() {
    try {
      LocaleConfigService localeConfigService = CommonsUtils.getService(LocaleConfigService.class);
      LocaleConfig defaultLocaleConfig = localeConfigService == null ? null : localeConfigService.getDefaultLocaleConfig();
      String language = defaultLocaleConfig == null || defaultLocaleConfig.getLocale() == null ? null
                                                                                                : defaultLocaleConfig.getLocale()
                                                                                                                     .getLanguage();
      return StringUtils.defaultIfBlank(language, "en");
    } catch (Exception e) {
      return "en";
    }
  }

  /**
   * The field list the settings drawer reads: the mapping view, plus the
   * virtual collaborative-activity field, a keyword no document carries. The
   * entry is added to this answer only, never to the view the storage writes
   * into a new weekly index at a rollover, so the field stays virtual.
   *
   * @param mappings the mapping view, left as it is
   * @return a new set holding the view and the virtual entry
   */
  protected static Set<StatisticFieldMapping> withVirtualFields(Set<StatisticFieldMapping> mappings) {
    Set<StatisticFieldMapping> fields = new HashSet<>(mappings);
    fields.add(new StatisticFieldMapping(CollaborativeActivityService.FIELD_NAME, "keyword", false, false));
    return fields;
  }

  /**
   * Builds a sheet name POI accepts from a user-typed title: the characters
   * a sheet name cannot contain (: / \ ? * [ ] and a leading or trailing
   * quote) are replaced and the name is cut to 31 characters, instead of
   * letting {@link Workbook#createSheet(String)} throw on them.
   */
  protected static String safeSheetName(String title, String fallback) {
    String name = StringUtils.defaultIfBlank(StringUtils.trimToNull(title), fallback);
    return WorkbookUtil.createSafeSheetName(name);
  }

  protected void readSettingsReadOnly(ResourceRequest request,
                                      ResourceResponse response) throws PortletException, IOException {
    throw new UnsupportedOperationException();
  }

  protected abstract String getViewPagePath();

  protected abstract Class<T> getFilterClass();

  protected abstract void readSettings(ResourceRequest request,
                                       ResourceResponse response) throws PortletException,
                                                                  IOException;

  protected abstract void readData(ResourceRequest request,
                                   ResourceResponse response) throws PortletException, IOException;

  protected void readSamples(ResourceRequest request,
                             ResourceResponse response) throws PortletException, IOException {
    throw new UnsupportedOperationException();
  }

  protected void exportExcel(ResourceRequest request,
                             ResourceResponse response) throws PortletException, IOException {
    throw new UnsupportedOperationException();
  }

  protected T getFilterFromPreferences(ResourceRequest request) {
    T filter = null;
    PortletPreferences preferences = request == null ? null : request.getPreferences();
    if (preferences != null) {
      String analyticsFilterString = preferences.getValue("settings", null);
      if (StringUtils.isNotBlank(analyticsFilterString)) {
        filter = AnalyticsUtils.fromJsonString(analyticsFilterString, getFilterClass());
      }
    }
    try {
      if (filter == null) {
        filter = getFilterClass().getConstructor().newInstance();
      }
    } catch (Exception e) {
      LOG.debug("Error while instanciating object.", e);
    }
    return clone(filter);
  }

  protected SearchScope getSearchScope(PortletRequest request) { // NOSONAR
    PortletSession portletSession = request.getPortletSession();
    SearchScope searchScopeFromCache = getSearchScopeFromCache(portletSession);
    if (searchScopeFromCache != null) {
      return searchScopeFromCache;
    }
    ConversationState current = ConversationState.getCurrent();
    if (current == null || current.getIdentity() == null) {
      return cacheSearchScope(portletSession, SearchScope.NONE);
    }
    Identity identity = current.getIdentity();
    String userId = identity.getUserId();
    if (StringUtils.isBlank(userId) || StringUtils.equals(userId, IdentityConstants.ANONIM)
        || StringUtils.equals(userId, IdentityConstants.SYSTEM)) {
      return cacheSearchScope(portletSession, SearchScope.NONE);
    }

    List<String> groupIds = getAnalyticsService().getAdministratorsPermissions();
    for (String groupId : groupIds) {
      if (StringUtils.isNotBlank(groupId) && identity.isMemberOf(MembershipEntry.parse(groupId))) {
        return cacheSearchScope(portletSession, SearchScope.GLOBAL);
      }
    }

    groupIds = getAnalyticsService().getViewAllPermissions();
    for (String groupId : groupIds) {
      if (StringUtils.isNotBlank(groupId) && identity.isMemberOf(MembershipEntry.parse(groupId))) {
        return cacheSearchScope(portletSession, SearchScope.GLOBAL);
      }
    }

    groupIds = getAnalyticsService().getViewPermissions();
    boolean canView = false;
    for (String groupId : groupIds) {
      if (StringUtils.isNotBlank(groupId) && identity.isMemberOf(MembershipEntry.parse(groupId))) {
        canView = true;
        break;
      }
    }

    if (!canView) {
      return cacheSearchScope(portletSession, SearchScope.NONE);
    }

    Space space = SpaceUtils.getSpaceByContext();
    if (space != null) {
      if (getSpaceService().canViewSpace(space, userId)) {
        return cacheSearchScope(portletSession, SearchScope.SPACE);
      } else {
        return cacheSearchScope(portletSession, SearchScope.NONE);
      }
    }

    if (Utils.isOwner() || StringUtils.isBlank(Utils.getOwnerRemoteId())) {
      return cacheSearchScope(portletSession, SearchScope.USER);
    } else {
      return cacheSearchScope(portletSession, SearchScope.NONE);
    }
  }

  protected boolean canModifySettings(PortletRequest request) {
    PortletSession portletSession = request.getPortletSession();
    Boolean canModifyFromCache = getCanModifySettingsFromCache(portletSession);
    if (canModifyFromCache != null) {
      return canModifyFromCache;
    }
    ConversationState current = ConversationState.getCurrent();
    if (current == null || current.getIdentity() == null) {
      return cacheChartModificationAccessPermission(portletSession, false);
    }
    Identity identity = current.getIdentity();
    String userId = identity.getUserId();
    if (StringUtils.isBlank(userId) || StringUtils.equals(userId, IdentityConstants.ANONIM)
        || StringUtils.equals(userId, IdentityConstants.SYSTEM)) {
      return cacheChartModificationAccessPermission(portletSession, false);
    }
    List<String> groupIds = getAnalyticsService().getAdministratorsPermissions();
    for (String groupId : groupIds) {
      if (StringUtils.isNotBlank(groupId) && identity.isMemberOf(MembershipEntry.parse(groupId))) {
        return cacheChartModificationAccessPermission(portletSession, true);
      }
    }
    Space space = SpaceUtils.getSpaceByContext();
    if (space != null) {
      boolean canModify = getSpaceService().canManageSpaceLayout(space, userId);
      return cacheChartModificationAccessPermission(portletSession, canModify);
    }
    return cacheChartModificationAccessPermission(portletSession, false);
  }

  protected void addJSONParam(JSONObject jsonResponse, String paramName, Object paramValue) throws PortletException {
    try {
      jsonResponse.put(paramName, paramValue);
    } catch (JSONException e) {
      throw new PortletException("Error adding parameter to JSON", e);
    }
  }

  protected void addTimeZoneFilter(ResourceRequest request, AbstractAnalyticsFilter filter) {
    String timeZone = request.getParameter("timeZone");
    if (StringUtils.isBlank(timeZone)) {
      filter.setTimeZone(ZoneOffset.UTC.getId());
    } else {
      filter.setTimeZone(timeZone);
    }
  }

  protected void addLanguageFilter(ResourceRequest request, AnalyticsFilter filter) {
    String lang = request.getParameter("lang");
    filter.setLang(lang);
  }

  protected void addSortFilter(AnalyticsFilter filter, String direction) {
    List<AnalyticsAggregation> xAxisAggregations = filter.getXAxisAggregations();
    for (AnalyticsAggregation analyticsAggregation : xAxisAggregations) {
      if (StringUtils.equals(AnalyticsUtils.FIELD_TIMESTAMP, analyticsAggregation.getField())) {
        analyticsAggregation.setSortDirection(direction);
      }
    }
  }

  protected void addLimitFilter(ResourceRequest request, AnalyticsFilter filter) {
    String limitString = request.getParameter("limit");
    if (StringUtils.isBlank(limitString)) {
      limitString = "10";
    }
    filter.setLimit(Long.parseLong(limitString));
  }

  protected void addPeriodFilter(ResourceRequest request, AnalyticsFilter filter) {
    String fromDateString = request.getParameter("min");
    String toDateString = request.getParameter("max");
    filter.addRangeFilter("timestamp", fromDateString, toDateString);
  }

  protected void addScopeFilter(ResourceRequest request, AnalyticsFilter filter) throws PortletException {
    SearchScope scope = getSearchScope(request);
    switch (scope) {
      case GLOBAL:
        addSpaceOnlyFilter(filter);
        break;
      case NONE:
        throw new PortletException("Not allowed to access information");
      case SPACE:
        Space space = SpaceUtils.getSpaceByContext();
        filter.addEqualFilter("spaceId", space.getId());
        break;
      case USER:
        String viewerIdentityId = Utils.getViewerIdentity().getId();
        filter.addEqualFilter("userId", viewerIdentityId);
        break;
    }
  }

  /**
   * Forces the restriction of the results to the current space data, no
   * matter the viewer's permissions, when the chart settings explicitly
   * enable it (used to keep space administrators from being able to widen a
   * chart deployed on a space page beyond that space's own data).
   */
  private void addSpaceOnlyFilter(AnalyticsFilter filter) {
    if (filter.isSpaceOnly()) {
      Space space = SpaceUtils.getSpaceByContext();
      if (space != null) {
        filter.addEqualFilter("spaceId", space.getId());
      }
    }
  }

  /**
   * Answers the values of a field for the chart settings drawer, to the
   * holder of the right to modify the chart settings only, over the samples
   * that right covers: the whole index for the analytics administrators, the
   * context space's samples for a space layout manager. The values of a
   * field are the content of the samples (names, inputs, outputs), so the
   * drawer's right is not enough on its own to read the whole index.
   */
  private void readFieldValues(ResourceRequest request, ResourceResponse response) throws PortletException, IOException {
    if (!canModifySettings(request)) {
      throw new PortletException(FIELD_VALUES_REFUSED_MESSAGE);
    }
    AnalyticsFilter scopeFilter = new AnalyticsFilter();
    addFieldValuesScopeFilter(request, scopeFilter);

    String field = request.getParameter("field");
    int limit = NumberUtils.toInt(request.getParameter("limit"), DEFAULT_FIELD_VALUES_LIMIT);
    if (StringUtils.isNotBlank(field)) {
      List<StatisticFieldValue> fieldValues = getAnalyticsService().retrieveFieldValues(field, limit, scopeFilter.getFilters());
      response.getWriter().write(AnalyticsUtils.toJsonString(fieldValues));
      response.setContentType("application/json");
    } else {
      response.getWriter().write("[]");
      response.setContentType("application/json");
    }
  }

  /**
   * Scopes the field values to what the right that let the caller in covers.
   * A member of the administrators permissions reads the whole index. Any
   * other caller got in as the space layout manager of the context space: the
   * values are counted over that space's samples, whatever view-all
   * permission the caller also holds. A space manager in neither the view nor
   * the view-all permissions is refused, as is a caller with no context space
   * (not reachable through {@code canModifySettings}, which grants a
   * non-administrator on a space page only).
   */
  private void addFieldValuesScopeFilter(ResourceRequest request, AnalyticsFilter filter) throws PortletException {
    if (isAnalyticsAdministrator()) {
      return;
    }
    Space space = SpaceUtils.getSpaceByContext();
    if (space == null || getSearchScope(request) == SearchScope.NONE) {
      throw new PortletException(FIELD_VALUES_REFUSED_MESSAGE);
    }
    filter.addEqualFilter("spaceId", space.getId());
  }

  private boolean isAnalyticsAdministrator() {
    ConversationState current = ConversationState.getCurrent();
    Identity identity = current == null ? null : current.getIdentity();
    if (identity == null) {
      return false;
    }
    for (String groupId : getAnalyticsService().getAdministratorsPermissions()) {
      if (StringUtils.isNotBlank(groupId) && identity.isMemberOf(MembershipEntry.parse(groupId))) {
        return true;
      }
    }
    return false;
  }

  protected AnalyticsService getAnalyticsService() {
    if (analyticsService == null) {
      analyticsService = CommonsUtils.getService(AnalyticsService.class);
    }
    return analyticsService;
  }

  protected SpaceService getSpaceService() {
    if (spaceService == null) {
      spaceService = CommonsUtils.getService(SpaceService.class);
    }
    return spaceService;
  }

  private Boolean getCanModifySettingsFromCache(PortletSession portletSession) {
    return (Boolean) portletSession.getAttribute(CAN_MODIFY_CHART_SETTINGS);
  }

  private boolean cacheChartModificationAccessPermission(PortletSession portletSession, boolean canModify) {
    if (!PropertyManager.isDevelopping()) {
      portletSession.setAttribute(CAN_MODIFY_CHART_SETTINGS, canModify);
    }
    return canModify;
  }

  private SearchScope getSearchScopeFromCache(PortletSession portletSession) {
    return (SearchScope) portletSession.getAttribute(ANALYTICS_SEARCH_SCOPE);
  }

  private SearchScope cacheSearchScope(PortletSession portletSession, SearchScope searchScope) {
    if (!PropertyManager.isDevelopping()) {
      portletSession.setAttribute(ANALYTICS_SEARCH_SCOPE, searchScope);
    }
    return searchScope;
  }

  @SuppressWarnings("unchecked")
  private T clone(T filter) {
    try {
      return filter == null ? null : (T) filter.getClass().getDeclaredMethod("clone").invoke(filter);
    } catch (Exception e) {
      LOG.debug("Error while cloning object. Returning original one.", e);
      return filter;
    }
  }

  /**
   * Excel number format per date-histogram interval, for the intervals a
   * spreadsheet can render faithfully from a real date value.
   * <p>
   * The day format is Excel's builtin "m/d/yy" (format index 14), which
   * Excel renders using the *reader's* own short-date convention rather
   * than the literal pattern, so a French and an English reader each see
   * their own. The coarser ones spell out a pattern because no locale-aware
   * builtin exists for them.
   * <p>
   * Absent on purpose: quarter and ISO-week (no faithful spreadsheet format
   * token — a real date value would display as its first day, losing the
   * "Q3 2026" / "W37-2026" the chart shows) and hour, whose bucket key is an
   * hour of day (0-23) cumulated over the period, not an instant. Those keep
   * the textual label.
   */
  private static final Map<String, String> EXCEL_DATE_FORMATS = Map.of(AnalyticsAggregation.YEAR_INTERVAL,
                                                                       "yyyy",
                                                                       AnalyticsAggregation.MONTH_INTERVAL,
                                                                       "mmm yyyy",
                                                                       AnalyticsAggregation.DAY_INTERVAL,
                                                                       "m/d/yy",
                                                                       AnalyticsAggregation.MINUTE_INTERVAL,
                                                                       "yyyy-mm-dd hh:mm",
                                                                       AnalyticsAggregation.SECOND_INTERVAL,
                                                                       "yyyy-mm-dd hh:mm:ss");

  /**
   * Writes an epoch-milliseconds value as a real date-time cell.
   * <p>
   * Used for a column aggregating a date *field* (a MAX over a "last
   * connection" field, say): the aggregation type is MAX, not DATE, so it is
   * not a date histogram and has no interval — but its value is still an
   * instant, and written as a plain number it reaches the reader as
   * 1.75941E+12.
   *
   * @return {@code true} when the cell was written as a date, {@code false}
   *         when the value is not epoch millis and the caller should fall
   *         back
   */
  protected boolean writeTimestampCell(Cell cell, String value, ZoneId zoneId, Map<String, CellStyle> styles) {
    long timestamp;
    try {
      // Parsed as a decimal, not with Long.parseLong: a metric aggregation's
      // value arrives from Elasticsearch as a JSON floating-point literal and
      // org.json turns it into a BigDecimal, whose toString is scientific
      // notation ("1.75941E+12"). Long.parseLong rejects that, which left the
      // one case this method exists for - a MIN/MAX over a date field -
      // falling through to a plain number in the reader's spreadsheet.
      timestamp = new BigDecimal(StringUtils.trim(value)).longValueExact();
    } catch (NumberFormatException | ArithmeticException e) {
      // Not a whole number of milliseconds: not an instant
      return false;
    }
    if (timestamp <= 0) {
      // A "never connected" style zero is not a date, and would export as
      // 1 January 1970
      return false;
    }
    writeDateValue(cell, timestamp, zoneId, styles, "yyyy-mm-dd hh:mm");
    return true;
  }

  /**
   * Writes a date bucket as a real date-typed cell instead of the localized
   * label the chart displays.
   * <p>
   * A label such as "1 sept. 2026" written as text is only a picture of a
   * date to a spreadsheet: it cannot be sorted chronologically (it sorts
   * lexicographically, so "10 août" lands before "1 sept."), filtered by
   * period, or fed to a date formula, and no cell formatting recovers it
   * because the underlying value is a string. A date-typed cell carries the
   * instant itself and each reader's Excel renders it in their own locale.
   *
   * @param cell        cell to write
   * @param aggregation the aggregation the bucket belongs to
   * @param key         the raw bucket key, epoch milliseconds for a date
   *                      histogram
   * @param zoneId      time zone the buckets were aligned on, so the written
   *                      wall-clock date is the one the chart shows
   * @param styles      per-workbook cache of the created cell styles: a
   *                      workbook holds a bounded number of them, so one per
   *                      cell would both bloat the file and eventually hit
   *                      that limit
   * @return {@code true} when the cell was written as a date, {@code false}
   *         when this bucket has no faithful date representation and the
   *         caller should fall back to the textual label
   */
  protected boolean writeDateCell(Cell cell,
                                  AnalyticsAggregation aggregation,
                                  String key,
                                  ZoneId zoneId,
                                  Map<String, CellStyle> styles) {
    if (aggregation == null || StringUtils.isBlank(key)) {
      return false;
    }
    String excelFormat = EXCEL_DATE_FORMATS.get(aggregation.getInterval());
    if (excelFormat == null) {
      return false;
    }
    long timestamp;
    try {
      timestamp = Long.parseLong(key);
    } catch (NumberFormatException e) {
      // Not an epoch-millis bucket key after all: the textual label is the
      // only representation left
      LOG.debug("Analytics export: bucket key '{}' is not a timestamp, exporting its label instead", key, e);
      return false;
    }
    writeDateValue(cell, timestamp, zoneId, styles, excelFormat);
    return true;
  }

  private void writeDateValue(Cell cell, long timestamp, ZoneId zoneId, Map<String, CellStyle> styles, String excelFormat) {
    Workbook workbook = cell.getSheet().getWorkbook();
    CellStyle style = styles.computeIfAbsent(excelFormat, format -> {
      CellStyle createdStyle = workbook.createCellStyle();
      createdStyle.setDataFormat(workbook.createDataFormat().getFormat(format));
      return createdStyle;
    });
    // setCellValue(LocalDateTime) writes the wall-clock value as-is, unlike
    // the Date overload which would re-read it through the server's default
    // time zone
    cell.setCellValue(LocalDateTime.ofInstant(Instant.ofEpochMilli(timestamp),
                                              zoneId == null ? ZoneOffset.UTC : zoneId));
    cell.setCellStyle(style);
  }

  enum SearchScope {
    USER,
    SPACE,
    GLOBAL,
    NONE
  }
}
