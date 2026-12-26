/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.publish.ivy.IvyPublication;
import org.gradle.api.publish.maven.MavenPublication;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.bundling.Zip;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.gradle.GlassBoxExtension;
import com.macstab.glassbox.gradle.GlassBoxGradlePlugin;

class VerificationWiringTest {

  private final Project project = ProjectBuilder.builder().build();

  @TempDir Path dir;

  @Test
  void theLibraryCopiesCheckedAreThoseOfTheConfiguredSuitesThatAreSourceSets() {
    project.getPluginManager().apply("java");
    project.getPluginManager().apply("com.macstab.glassbox");
    project.getExtensions().getByType(SourceSetContainer.class).create("integrationTest");
    project
        .getExtensions()
        .getByType(GlassBoxExtension.class)
        .getSuites()
        .set(List.of("test", "integrationTest", "noSuchSuite"));
    VerifyNoLeakTask verify =
        (VerifyNoLeakTask) project.getTasks().getByName(GlassBoxGradlePlugin.VERIFY_TASK);

    assertThat(verify.getLibraryClasses().getFiles())
        .containsExactly(librariesDirectory("test"), librariesDirectory("integrationTest"));
  }

  @Test
  void theMainSourceSetAsASuiteFailsTheLibraryCopiesWithAGlassBoxMessage() {
    project.getPluginManager().apply("java");
    project.getPluginManager().apply("com.macstab.glassbox");
    project
        .getExtensions()
        .getByType(GlassBoxExtension.class)
        .getSuites()
        .set(List.of("test", "main"));
    VerifyNoLeakTask verify =
        (VerifyNoLeakTask) project.getTasks().getByName(GlassBoxGradlePlugin.VERIFY_TASK);

    assertThatThrownBy(() -> verify.getLibraryClasses().getFiles())
        .hasStackTraceContaining("GlassBox: suites")
        .hasStackTraceContaining("\"main\"");
  }

  private File librariesDirectory(String suite) {
    return LibrariesWiring.librariesTask(project, suite)
        .get()
        .getOutputDirectory()
        .get()
        .getAsFile();
  }

  @Test
  void anArchiveTaskThatWroteNoArchiveIsRecordedButNotChecked() {
    Zip zip = project.getTasks().register("dist", Zip.class).get();
    zip.getDestinationDirectory().set(dir.toFile());
    File archive = zip.getArchiveFile().get().getAsFile();
    ArchivesBuiltInThisBuild builtArchives = builtArchives();

    // The policy does not exist: reading it would fail, so only an archive that is there is read.
    selfCheck(builtArchives).execute(zip);

    assertThat(archive).doesNotExist();
    assertThat(builtArchives.isBuilt(archive.toPath())).isTrue();
  }

  @Test
  void anArchiveTaskThatWroteItsArchiveChecksIt() throws IOException {
    Zip zip = project.getTasks().register("dist", Zip.class).get();
    zip.getDestinationDirectory().set(dir.toFile());
    Files.write(zip.getArchiveFile().get().getAsFile().toPath(), new byte[] {1});

    assertThatThrownBy(() -> selfCheck(builtArchives()).execute(zip))
        .isInstanceOf(UncheckedIOException.class)
        .hasMessageContaining("missing-policy.json");
  }

  private ArchivesBuiltInThisBuild builtArchives() {
    return project
        .getGradle()
        .getSharedServices()
        .registerIfAbsent("built", ArchivesBuiltInThisBuild.class, spec -> {})
        .get();
  }

  private VerificationWiring.ArchiveSelfCheck selfCheck(ArchivesBuiltInThisBuild builtArchives) {
    return new VerificationWiring.ArchiveSelfCheck(
        project.files(),
        project.files(),
        project.getLayout().getBuildDirectory().dir("glassbox"),
        project
            .getLayout()
            .file(project.provider(() -> dir.resolve("missing-policy.json").toFile())),
        project.provider(() -> true),
        project.getObjects().fileProperty(),
        project.provider(() -> builtArchives),
        project
            .getGradle()
            .getSharedServices()
            .registerIfAbsent(
                "warnings",
                DisabledCheckWarnings.class,
                spec -> {
                  spec.getParameters().getFailOnLeak().set(true);
                  spec.getParameters().getAllowGlassBoxInMain().set(false);
                }));
  }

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
  void aPublishToIvyRepositoryTaskPublishes() {
    project.getPluginManager().apply("java");
    project.getPluginManager().apply("ivy-publish");
    project
        .getExtensions()
        .configure(
            PublishingExtension.class,
            publishing -> {
              publishing
                  .getPublications()
                  .create(
                      "lib",
                      IvyPublication.class,
                      publication -> publication.from(project.getComponents().getByName("java")));
              publishing
                  .getRepositories()
                  .ivy(repo ->
                      repo.setUrl(project.getLayout().getBuildDirectory().get().getAsFile()));
            });
    Task publish = project.getTasks().getByName("publishLibPublicationToIvyRepository");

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
