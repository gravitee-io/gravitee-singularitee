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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * A class or a native library that does not link is a failure of the model being built, and
 * has to reach whoever waits for that model.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
class EngineLinkageTest {

  private static String missingClass() {
    throw new NoClassDefFoundError("binding/Missing");
  }

  private static String missingLibrary(String model) {
    throw new UnsatisfiedLinkError("no binding in java.library.path for " + model);
  }

  @Test
  void a_construction_that_links_returns_its_value() throws Throwable {
    assertThat(EngineLinkage.checked(() -> "engine").call()).isEqualTo("engine");
    assertThat(EngineLinkage.checked((String model) -> model + " engine").apply("m")).isEqualTo(
      "m engine"
    );
  }

  @Test
  void a_missing_class_becomes_a_failure_that_keeps_its_cause() {
    assertThatThrownBy(() -> EngineLinkage.checked(() -> missingClass()).call())
      .isInstanceOf(EngineLinkageException.class)
      .hasMessageContaining("binding/Missing")
      .extracting(e -> ((EngineLinkageException) e).linkageError())
      .isInstanceOf(NoClassDefFoundError.class);
  }

  @Test
  void a_missing_native_library_becomes_a_failure_too() {
    assertThatThrownBy(() ->
      EngineLinkage.checked((String model) -> missingLibrary(model)).apply("m")
    )
      .isInstanceOf(EngineLinkageException.class)
      .hasCauseInstanceOf(UnsatisfiedLinkError.class);
  }

  @Test
  void a_construction_runs_with_the_class_loader_that_defined_it_as_context() throws Throwable {
    Thread thread = Thread.currentThread();
    ClassLoader caller = thread.getContextClassLoader();
    ClassLoader engine = EngineLinkageTest.class.getClassLoader();
    ClassLoader other = new ClassLoader("other", engine) {};
    thread.setContextClassLoader(other);
    try {
      assertThat(
        EngineLinkage.checked(() -> Thread.currentThread().getContextClassLoader()).call()
      ).isSameAs(engine);
      assertThat(
        EngineLinkage.checked((String model) ->
          Thread.currentThread().getContextClassLoader()
        ).apply("m")
      ).isSameAs(engine);
      assertThat(thread.getContextClassLoader()).isSameAs(other);
    } finally {
      thread.setContextClassLoader(caller);
    }
  }

  @Test
  void the_context_class_loader_of_the_thread_is_restored_when_a_construction_fails() {
    Thread thread = Thread.currentThread();
    ClassLoader caller = thread.getContextClassLoader();
    ClassLoader other = new ClassLoader("other", caller) {};
    thread.setContextClassLoader(other);
    try {
      assertThatThrownBy(() -> EngineLinkage.checked(() -> missingClass()).call()).isInstanceOf(
        EngineLinkageException.class
      );
      assertThat(thread.getContextClassLoader()).isSameAs(other);
    } finally {
      thread.setContextClassLoader(caller);
    }
  }

  @Test
  void any_other_failure_is_left_as_it_is() {
    var failure = new IllegalArgumentException("bad model");

    assertThatThrownBy(() ->
      EngineLinkage.checked(() -> {
        throw failure;
      }).call()
    ).isSameAs(failure);
  }

  @Test
  void on_a_scheduler_thread_the_failure_reaches_the_subscriber() {
    Single.fromCallable(EngineLinkage.checked(() -> missingClass()))
      .subscribeOn(Schedulers.io())
      .test()
      .awaitDone(10, TimeUnit.SECONDS)
      .assertError(EngineLinkageException.class);
  }

  @Test
  void in_a_mapping_step_the_failure_reaches_the_subscriber() {
    Single.just("m")
      .observeOn(Schedulers.io())
      .map(EngineLinkage.checked(model -> missingLibrary(model)))
      .test()
      .awaitDone(10, TimeUnit.SECONDS)
      .assertError(EngineLinkageException.class);
  }
}
