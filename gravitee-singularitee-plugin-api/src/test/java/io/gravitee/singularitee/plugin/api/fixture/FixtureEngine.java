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
package io.gravitee.singularitee.plugin.api.fixture;

import io.gravitee.singularitee.engine.api.ModelEngine;
import io.gravitee.singularitee.plugin.api.EngineJournal;
import io.gravitee.singularitee.plugin.api.EngineLinkage;
import io.gravitee.singularitee.plugin.api.EnginePlugin;
import io.gravitee.singularitee.plugin.api.EngineServices;
import io.gravitee.singularitee.plugin.api.ModelTypeProvider;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * An engine plugin as a zip would carry it: the test hides this package from the platform
 * loader, so each engine loader defines its own copy. Serves the model type named after the
 * engine, and every load fails with {@code built <name>}.
 */
public abstract class FixtureEngine implements EnginePlugin {

  private final String name;

  protected FixtureEngine(String name) {
    this.name = name;
  }

  @Override
  public List<ModelTypeProvider<?>> modelTypes() {
    return List.of(
      new ModelTypeProvider<String>(
        name,
        (modelId, blocks, ctx) -> "config of " + modelId,
        (request, services) -> {
          EngineJournal.record(name, "load");
          if (EngineJournal.UNLINKED.contains(name)) {
            throw new NoClassDefFoundError("binding/of/" + name);
          }
          if (EngineJournal.UNLINKED_LATER.contains(name)) {
            return Single.fromCallable(EngineLinkage.checked(() -> unlinked())).subscribeOn(
              Schedulers.io()
            );
          }
          Executor builder = EngineJournal.BUILDERS.get(name);
          if (builder != null) {
            return Single.fromCallable(EngineLinkage.checked(() -> built())).subscribeOn(
              Schedulers.from(builder)
            );
          }
          return Single.error(new IllegalStateException("built " + name));
        }
      )
    );
  }

  private ModelEngine unlinked() {
    throw new NoClassDefFoundError("binding/of/" + name);
  }

  private ModelEngine built() {
    EngineJournal.record(name, "build");
    throw new IllegalStateException("built " + name);
  }

  @Override
  public void initialize(EngineServices services) {
    EngineJournal.record(name, "initialize");
    if (EngineJournal.FAILING.contains(name)) {
      throw new UnsatisfiedLinkError("native library of " + name + " missing");
    }
  }

  @Override
  public void shutdown() {
    EngineJournal.record(name, "shutdown");
  }

  /** An engine with no link to another. */
  public static final class Alpha extends FixtureEngine {

    public Alpha() {
      super("alpha");
    }
  }

  /** An engine the tests link to {@link Alpha}. */
  public static final class Beta extends FixtureEngine {

    public Beta() {
      super("beta");
    }
  }

  /** A third engine, linked or not depending on the test. */
  public static final class Gamma extends FixtureEngine {

    public Gamma() {
      super("gamma");
    }
  }

  /** A second provider of the type {@link Alpha} serves. */
  public static final class AlphaAgain extends FixtureEngine {

    public AlphaAgain() {
      super("alpha");
    }
  }

  /** A manifest class that is not an engine. */
  public static final class NotAnEngine {

    public NotAnEngine() {}
  }
}
