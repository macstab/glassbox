/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;

class VerificationWiringTest {

  private final Project project = ProjectBuilder.builder().build();

  @Test
  void aPublishToRepositoryTaskPublishes() {
    project.getPluginManager().apply("java");
    project.getPluginManager().apply("maven-publish");
    project
        .getExtensions()
        .configure(
            PublishingExtension.class,
            publishing -> {
              publishing
                  .getPublications()
                  .create(
                      "lib",
                      MavenPublication.class,
                      publication -> publication.from(project.getComponents().getByName("java")));
              publishing
                  .getRepositories()
                  .maven(repo ->
                      repo.setUrl(project.getLayout().getBuildDirectory().get().getAsFile()));
            });
    Task publish = project.getTasks().getByName("publishLibPublicationToMavenRepository");

    assertThat(VerificationWiring.isPublishing(publish)).isTrue();
  }

  @Test
  void aDescriptorGeneratorOfThePublishingGroupPublishesNothing() {
    Task descriptor = project.getTasks().register("generatePomFileForLibPublication").get();
    descriptor.setGroup("publishing");

    assertThat(VerificationWiring.isPublishing(descriptor)).isFalse();
  }

  @Test
  void anotherPublisherIsRecognisedByTheGroupOnly() {
    Task artifactory = project.getTasks().register("artifactoryPublish").get();
    artifactory.setGroup("Publishing");
    Task docs = project.getTasks().register("publishDocs").get();

    assertThat(VerificationWiring.isPublishing(artifactory)).isTrue();
    assertThat(VerificationWiring.isPublishing(docs)).isFalse();
  }

  @Test
  void aKnownPublisherIsRecognisedByNameEvenWithoutAGroup() {
    Task pluginPortal = project.getTasks().register("publishPlugins").get();
    Task artifactory = project.getTasks().register("artifactoryPublish").get();

    assertThat(VerificationWiring.isPublishing(pluginPortal)).isTrue();
    assertThat(VerificationWiring.isPublishing(artifactory)).isTrue();
  }

  @Test
  void aTaskThatOnlyLooksLikeAPublisherPublishesNothing() {
    Task docs = project.getTasks().register("publishDocs").get();
    Task similar = project.getTasks().register("publishPluginsDryRun").get();

    assertThat(VerificationWiring.isPublishing(docs)).isFalse();
    assertThat(VerificationWiring.isPublishing(similar)).isFalse();
  }
}
