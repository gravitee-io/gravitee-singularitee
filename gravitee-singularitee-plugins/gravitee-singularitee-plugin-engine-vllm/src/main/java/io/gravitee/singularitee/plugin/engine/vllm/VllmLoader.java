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
package io.gravitee.singularitee.plugin.engine.vllm;

import io.reactivex.rxjava3.core.Scheduler;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.concurrent.Executors;

/**
 * Where vLLM models load: one platform thread that lives as long as the process. The load runs
 * the model on the loading thread, and runtimes under vLLM (MLX on Metal) keep per-thread state
 * holding Python objects that is freed when that thread exits, crashing the JVM. A pool thread
 * exits once idle, so vLLM loads never run on one. The thread starts on the first vLLM load.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
final class VllmLoader {

  static final Scheduler SCHEDULER = Schedulers.from(
    Executors.newSingleThreadExecutor(runnable -> {
      Thread thread = new Thread(runnable, "vllm-loader");
      thread.setDaemon(true);
      return thread;
    })
  );

  private VllmLoader() {}
}
