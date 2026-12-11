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

/**
 * A model that could not be built because a class or a native library did not link. Unlike the
 * {@link LinkageError} it carries, it travels down a reactive stream like any other failure.
 *
 * @author Rémi SULTAN (remi.sultan at graviteesource.com)
 * @author GraviteeSource Team
 */
public final class EngineLinkageException extends RuntimeException {

  private final transient LinkageError linkageError;

  public EngineLinkageException(LinkageError linkageError) {
    super(linkageError.toString(), linkageError);
    this.linkageError = linkageError;
  }

  /** What did not link. */
  public LinkageError linkageError() {
    return linkageError;
  }
}
