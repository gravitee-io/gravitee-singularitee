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

import io.reactivex.rxjava3.functions.Function;
import java.util.concurrent.Callable;

/**
 * Guards the blocking construction of a model against a class or a native library that does
 * not link: the jar of an engine that is not installed, a native library missing on the host.
 *
 * <p>RxJava treats a {@link LinkageError} as fatal: thrown inside an operator it is rethrown on
 * the scheduler thread and never reaches the subscriber, so the load would never end. Wrapped
 * here it becomes an {@link EngineLinkageException}, an ordinary failure of that load, which
 * the host reports with the engine and the optional engines that are not installed.
 *
 * <p>The construction also runs with the class loader that defined it, the engine's, as thread
 * context class loader. A factory defers the blocking construction to a scheduler thread, whose
 * context is whatever the thread was created with: a library that finds its services through
 * the context class loader would search the platform, or another engine.
 *
 * <p>An engine factory wraps every step that touches its binding:
 *
 * <pre>{@code
 * Single.fromCallable(EngineLinkage.checked(() -> create(request, services)))
 * resolved.map(EngineLinkage.checked(model -> create(model, services)))
 * }</pre>
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class EngineLinkage {

  private EngineLinkage() {}

  /**
   * {@code construction} in the context of its engine, failing with an
   * {@link EngineLinkageException} when it does not link.
   */
  public static <T> Callable<T> checked(Callable<T> construction) {
    ClassLoader engine = construction.getClass().getClassLoader();
    return () -> {
      ClassLoader previous = enter(engine);
      try {
        return construction.call();
      } catch (LinkageError e) {
        throw new EngineLinkageException(e);
      } finally {
        leave(previous);
      }
    };
  }

  /**
   * {@code construction} in the context of its engine, failing with an
   * {@link EngineLinkageException} when it does not link.
   */
  public static <T, R> Function<T, R> checked(Function<T, R> construction) {
    ClassLoader engine = construction.getClass().getClassLoader();
    return input -> {
      ClassLoader previous = enter(engine);
      try {
        return construction.apply(input);
      } catch (LinkageError e) {
        throw new EngineLinkageException(e);
      } finally {
        leave(previous);
      }
    };
  }

  /** Makes {@code loader} the context class loader of this thread; returns the one it replaces. */
  static ClassLoader enter(ClassLoader loader) {
    Thread thread = Thread.currentThread();
    ClassLoader previous = thread.getContextClassLoader();
    thread.setContextClassLoader(loader);
    return previous;
  }

  static void leave(ClassLoader previous) {
    Thread.currentThread().setContextClassLoader(previous);
  }
}
