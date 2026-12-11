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

  /** {@code construction}, failing with an {@link EngineLinkageException} when it does not link. */
  public static <T> Callable<T> checked(Callable<T> construction) {
    return () -> {
      try {
        return construction.call();
      } catch (LinkageError e) {
        throw new EngineLinkageException(e);
      }
    };
  }

  /** {@code construction}, failing with an {@link EngineLinkageException} when it does not link. */
  public static <T, R> Function<T, R> checked(Function<T, R> construction) {
    return input -> {
      try {
        return construction.apply(input);
      } catch (LinkageError e) {
        throw new EngineLinkageException(e);
      }
    };
  }
}
