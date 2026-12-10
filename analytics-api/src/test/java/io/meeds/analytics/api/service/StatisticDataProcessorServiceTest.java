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
package io.meeds.analytics.api.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.meeds.analytics.model.StatisticData;
import io.meeds.analytics.model.StatisticDataQueueEntry;
import io.meeds.analytics.plugin.StatisticDataProcessorPlugin;

/**
 * The in-memory statistics queue removes an entry only once it is processed,
 * so an entry that keeps failing must be marked processed by the attempt that
 * is its last one: the processor selects it no more after that, and nothing
 * else would ever remove it.
 */
class StatisticDataProcessorServiceTest {

  private static final int             MAX_ATTEMPTS = 5;

  private StatisticDataProcessorService service;

  private List<StatisticDataProcessorPlugin> plugins;

  @BeforeEach
  void setUp() throws ReflectiveOperationException {
    service = new StatisticDataProcessorService();
    plugins = new ArrayList<>();
    Field field = StatisticDataProcessorService.class.getDeclaredField("dataProcessorPlugins");
    field.setAccessible(true);
    field.set(service, plugins);
  }

  @Test
  void anEntryThatFailedItsFifthAttemptLeavesTheQueue() {
    CountingPlugin plugin = new CountingPlugin("elasticsearch", Integer.MAX_VALUE);
    plugins.add(plugin);
    StatisticDataQueueEntry entry = entry("login");

    for (int attempt = 1; attempt < MAX_ATTEMPTS; attempt++) {
      service.process(List.of(entry));

      assertEquals(attempt, entry.getAttemptCount());
      assertTrue(entry.isError());
      assertFalse(entry.isProcessed(), "attempt " + attempt + " is not the last one");
    }
    service.process(List.of(entry));

    assertEquals(MAX_ATTEMPTS, entry.getAttemptCount());
    assertTrue(entry.isProcessed(), "the fifth failure leaves the queue");
    int attemptedBeforeRemoval = plugin.attempts;
    service.process(List.of(entry));
    assertEquals(attemptedBeforeRemoval, plugin.attempts, "a processed entry is not tried again");
  }

  @Test
  void anEntryThatSucceedsOnItsFifthAttemptIsProcessedByItsSuccess() {
    CountingPlugin plugin = new CountingPlugin("elasticsearch", 2 * (MAX_ATTEMPTS - 1));
    plugins.add(plugin);
    StatisticDataQueueEntry entry = entry("login");

    for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
      service.process(List.of(entry));
    }

    assertTrue(entry.isProcessed());
    assertEquals(Boolean.TRUE, entry.getProcessingStatus().get("elasticsearch"), "stored, not given up");
  }

  @Test
  void anEntryRefusedByOneOfSeveralProcessorsStillLeavesTheQueue() {
    // The attempt count goes up once per processor that ran the entry, so the
    // count can pass the last attempt on the success of another processor.
    plugins.add(new CountingPlugin("elasticsearch", Integer.MAX_VALUE));
    plugins.add(new CountingPlugin("other", 0));
    StatisticDataQueueEntry entry = entry("login");

    for (int round = 1; round <= MAX_ATTEMPTS && !entry.isProcessed(); round++) {
      service.process(List.of(entry));
    }

    assertTrue(entry.isProcessed());
    assertEquals(Boolean.FALSE, entry.getProcessingStatus().get("elasticsearch"));
    assertEquals(Boolean.TRUE, entry.getProcessingStatus().get("other"));
  }

  private static StatisticDataQueueEntry entry(String operation) {
    StatisticData data = new StatisticData();
    data.setModule("portal");
    data.setSubModule("ui");
    data.setOperation(operation);
    return new StatisticDataQueueEntry(data);
  }

  /**
   * Refuses the first {@code failures} documents it is given, one call being
   * one batch or one entry alone, then accepts everything.
   */
  private static class CountingPlugin implements StatisticDataProcessorPlugin {

    private final String id;

    private int          failures;

    private int          attempts;

    CountingPlugin(String id, int failures) {
      this.id = id;
      this.failures = failures;
    }

    @Override
    public String getId() {
      return id;
    }

    @Override
    public void process(List<StatisticDataQueueEntry> processorQueueEntries) {
      attempts++;
      if (failures > 0) {
        failures--;
        throw new IllegalStateException("document refused");
      }
    }

  }

}
