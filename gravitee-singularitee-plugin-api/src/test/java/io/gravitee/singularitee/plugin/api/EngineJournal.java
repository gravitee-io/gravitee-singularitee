/*
 * Copyright © 2015 The Gravitee team (http://gravitee.io)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.gravitee.singularitee.plugin.api;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * What the fixture engines did, and how they should misbehave. Lives outside the fixture
 * package so the platform loader of the test serves it: one journal for every engine loader.
 */
public final class EngineJournal {

  /** Calls in order, as {@code <engine>.<call>@<thread context class loader>}. */
  public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

  /** Engines whose {@code initialize} fails like a native library that does not load. */
  public static final Set<String> FAILING = ConcurrentHashMap.newKeySet();

  /** Engines whose factory fails like a binding whose jar is missing. */
  public static final Set<String> UNLINKED = ConcurrentHashMap.newKeySet();

  /** Engines whose factory fails the same way, on another thread, once the load is running. */
  public static final Set<String> UNLINKED_LATER = ConcurrentHashMap.newKeySet();

  private EngineJournal() {}

  public static void record(String engine, String call) {
    EVENTS.add(
      engine + "." + call + "@" + Thread.currentThread().getContextClassLoader().getName()
    );
  }

  public static void reset() {
    EVENTS.clear();
    FAILING.clear();
    UNLINKED.clear();
    UNLINKED_LATER.clear();
  }
}
