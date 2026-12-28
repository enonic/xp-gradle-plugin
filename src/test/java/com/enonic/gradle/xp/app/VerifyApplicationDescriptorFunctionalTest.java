package com.enonic.gradle.xp.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The descriptor in the sources is checked by a task, the one the jar packages by the jar: these go through a real build.
 */
class VerifyApplicationDescriptorFunctionalTest
{
    private static final String TASK = "verifyApplicationDescriptor";

    @TempDir
    File projectDir;

    private static final String TOOLCHAIN = "java { toolchain { languageVersion = JavaLanguageVersion.of(" +
        Runtime.version().feature() + ") } }\n";

    @BeforeEach
    void setUp()
        throws IOException
    {
        write( "settings.gradle", "plugins { id 'com.enonic.xp.settings' }\nrootProject.name = 'myapp'\n" );
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN );
        write( "gradle.properties", "appName = com.example.myapp\nversion = 1.0.0-SNAPSHOT\nxpVersion = 8.2.1\n" );
        Files.createDirectories( new File( projectDir, "src/main/resources" ).toPath() );
    }

    private void write( final String name, final String content )
        throws IOException
    {
        Files.writeString( new File( projectDir, name ).toPath(), content );
    }

    private void descriptor( final String content )
        throws IOException
    {
        write( "src/main/resources/enonic.yaml", content );
    }

    private GradleRunner runner()
    {
        return GradleRunner.create().withProjectDir( projectDir ).withPluginClasspath().withArguments( TASK );
    }

    @Test
    void descriptorAgreeingWithTheBuildPasses()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nname: \"com.example.myapp\"\nversion: \"1.0.0-SNAPSHOT\"\nminSystemVersion: \"8.2.0\"\n" +
                        "maxSystemVersion: \"9.0.0\"\ntitle: \"My app\"\n" );

        final BuildResult result = runner().build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + TASK ).getOutcome() );
    }

    @Test
    void descriptorWithoutTheFieldsPasses()
        throws IOException
    {
        descriptor( "kind: \"Application\"\ntitle: \"My app\"\nvendorName: \"Enonic AS\"\n" );

        final BuildResult result = runner().build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + TASK ).getOutcome() );
    }

    @Test
    void noDescriptorSkipsTheCheck()
    {
        final BuildResult result = runner().build();
        assertEquals( TaskOutcome.NO_SOURCE, result.task( ":" + TASK ).getOutcome() );
    }

    @Test
    void versionDisagreeingWithTheProjectFails()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nversion: \"1.0.1\"\n" );

        final BuildResult result = runner().buildAndFail();
        assertEquals( TaskOutcome.FAILED, result.task( ":" + TASK ).getOutcome() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares version [1.0.1] but the project version is [1.0.0-SNAPSHOT] (Bundle-Version)" ),
                    result.getOutput() );
    }

    @Test
    void nameDisagreeingWithTheApplicationNameFails()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nname: \"com.example.other\"\n" );

        final BuildResult result = runner().buildAndFail();
        assertTrue( result.getOutput().contains( "enonic.yaml declares name [com.example.other] but the application name is [com.example.myapp]" ),
                    result.getOutput() );
    }

    @Test
    void minSystemVersionHoldingTheXpVersionBuiltAgainstPasses()
        throws IOException
    {
        // xpVersion 8.2.1 alone would be written to the manifest as [8.2,9); the descriptor narrows the range to [8.2.1,9)
        descriptor( "kind: \"Application\"\nminSystemVersion: \"8.2.1\"\n" );

        final BuildResult result = runner().build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + TASK ).getOutcome() );
    }

    @Test
    void minSystemVersionAboveTheXpVersionBuiltAgainstFails()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nminSystemVersion: \"8.3.0\"\n" );

        final BuildResult result = runner().buildAndFail();
        assertTrue( result.getOutput().contains( "declares minSystemVersion [8.3.0] but the system version range is [[8.2,9)]" ), result.getOutput() );
        assertTrue( result.getOutput().contains( "app.systemVersion = \"[8.3.0,9.0.0)\"" ), result.getOutput() );
    }

    @Test
    void rangeDeclaredByTheBuildIsCompared()
        throws IOException
    {
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN + "app { systemVersion = '[8.2.1,9)' }\n" );
        descriptor( "kind: \"Application\"\nminSystemVersion: \"8.2.1\"\nmaxSystemVersion: \"9.0.0\"\n" );

        final BuildResult result = runner().build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + TASK ).getOutcome() );
    }

    /**
     * The Enonic starters run an npm build that writes into {@code build/resources/main} and make {@code jar} depend on it. The
     * check must read what that build produced, and Gradle must not see an undeclared dependency on it.
     */
    @Test
    void resourcesWrittenByAnotherTaskOfTheJarAreChecked()
        throws IOException
    {
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN +
            "tasks.register('npmBuild') {\n" +
            "    outputs.dir 'build/resources/main'\n" +
            "    doLast { file('build/resources/main/enonic.yaml').text = 'kind: Application\\nversion: \"2.0.0\"\\n' }\n" +
            "}\n" +
            "jar.dependsOn npmBuild\n" );

        final BuildResult result = GradleRunner.create().withProjectDir( projectDir ).withPluginClasspath().withArguments( "jar" ).buildAndFail();
        assertEquals( TaskOutcome.NO_SOURCE, result.task( ":" + TASK ).getOutcome() );
        assertEquals( TaskOutcome.SUCCESS, result.task( ":npmBuild" ).getOutcome() );
        assertEquals( TaskOutcome.FAILED, result.task( ":jar" ).getOutcome() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares version [2.0.0] but the project version is [1.0.0-SNAPSHOT]" ),
                    result.getOutput() );
    }

    @Test
    void jarRunsTheCheck()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nversion: \"1.0.1\"\n" );

        final BuildResult result = GradleRunner.create().withProjectDir( projectDir ).withPluginClasspath().withArguments( "jar" ).buildAndFail();
        assertEquals( TaskOutcome.FAILED, result.task( ":" + TASK ).getOutcome() );
        assertNull( result.task( ":jar" ) );
    }

    /**
     * The check is a task, and what it reads an input of it: a build reusing its configuration cache entry runs it again.
     */
    @Test
    void checkRunsWithTheConfigurationCacheReused()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nversion: \"1.0.1\"\n" );
        final GradleRunner runner = runner().withArguments( TASK, "--configuration-cache" );

        runner.buildAndFail();
        final BuildResult result = runner.buildAndFail();
        assertTrue( result.getOutput().contains( "Reusing configuration cache" ), result.getOutput() );
        assertEquals( TaskOutcome.FAILED, result.task( ":" + TASK ).getOutcome() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares version [1.0.1]" ), result.getOutput() );
    }

    /**
     * The check is for the jar: a build not making one (cleaning, listing tasks) is not failed by a descriptor that disagrees.
     */
    @Test
    void buildNotMakingTheJarIsNotChecked()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nversion: \"1.0.1\"\n" );

        final BuildResult result = runner().withArguments( "clean" ).build();
        assertEquals( TaskOutcome.UP_TO_DATE, result.task( ":clean" ).getOutcome() );
    }

    /**
     * The starters make {@code jar} wait for an npm build: a descriptor in the sources that disagrees fails the build before
     * it, not after.
     */
    @Test
    void descriptorInTheSourcesFailsTheBuildBeforeOtherTasks()
        throws IOException
    {
        // npmBuild waits for npmInstall, the way the starters do; a parallel build starts every task not ordered after the check
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN +
            "tasks.register('npmInstall') { doLast { println 'npm install ran' } }\n" +
            "tasks.register('npmBuild') {\n    dependsOn 'npmInstall'\n    outputs.dir 'build/resources/main'\n    doLast { println 'npm build ran' }\n}\n" +
            "jar.dependsOn npmBuild\n" );
        descriptor( "kind: \"Application\"\nname: \"com.example.other\"\n" );

        final BuildResult result = GradleRunner.create()
            .withProjectDir( projectDir )
            .withPluginClasspath()
            .withArguments( "jar", "--parallel", "--configuration-cache" )
            .buildAndFail();
        assertEquals( TaskOutcome.FAILED, result.task( ":" + TASK ).getOutcome() );
        assertNull( result.task( ":npmInstall" ) );
        assertNull( result.task( ":npmBuild" ) );
        assertNull( result.task( ":processResources" ) );
        assertTrue( !result.getOutput().contains( "npm install ran" ), result.getOutput() );
        assertTrue( !result.getOutput().contains( "npm build ran" ), result.getOutput() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares name [com.example.other] but the application name is [com.example.myapp]" ),
                    result.getOutput() );
    }

    /**
     * A value {@code processResources} fills in is not checked in the sources, where it is a placeholder, but in what the jar
     * packages.
     */
    @Test
    void placeholderIsCheckedAfterItIsFilledIn()
        throws IOException
    {
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN +
            "processResources { filesMatching('enonic.yaml') { expand(version: '1.0.1') } }\n" );
        descriptor( "kind: \"Application\"\nversion: \"${version}\"\n" );

        final BuildResult result = runner().withArguments( "jar" ).buildAndFail();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + TASK ).getOutcome() );
        assertEquals( TaskOutcome.SUCCESS, result.task( ":processResources" ).getOutcome() );
        assertEquals( TaskOutcome.FAILED, result.task( ":jar" ).getOutcome() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares version [1.0.1] but the project version is [1.0.0-SNAPSHOT]" ),
                    result.getOutput() );
    }

    /**
     * A descriptor that cannot be read fails the check, not the configuration: a build not making the jar goes on.
     */
    @Test
    void malformedDescriptorFailsTheCheckOnly()
        throws IOException
    {
        descriptor( "kind: \"Application\"\nversion: [1, 0]\n" );

        assertEquals( TaskOutcome.UP_TO_DATE, runner().withArguments( "clean" ).build().task( ":clean" ).getOutcome() );
        final BuildResult result = runner().buildAndFail();
        assertEquals( TaskOutcome.FAILED, result.task( ":" + TASK ).getOutcome() );
        assertTrue( result.getOutput().contains( "Field version of application descriptor enonic.yaml must be a string" ), result.getOutput() );
    }

    /**
     * A name a build step fills in is no default for the application name, and the build is configured without it.
     */
    @Test
    void namePlaceholderIsNoDefault()
        throws IOException
    {
        write( "gradle.properties", "version = 1.0.0-SNAPSHOT\nxpVersion = 8.2.1\n" );
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN +
            "processResources { filesMatching('enonic.yaml') { expand(name: 'com.example.other') } }\n" );
        descriptor( "kind: \"Application\"\nname: \"${name}\"\n" );

        final BuildResult result = runner().withArguments( "jar" ).buildAndFail();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + TASK ).getOutcome() );
        assertEquals( TaskOutcome.FAILED, result.task( ":jar" ).getOutcome() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares name [com.example.other] but the application name is [" ),
                    result.getOutput() );
    }

    /**
     * A descriptor the source set excludes is not packaged, so it is not checked either.
     */
    @Test
    void descriptorExcludedFromTheResourcesIsNotChecked()
        throws IOException
    {
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN + "sourceSets.main.resources.exclude 'enonic.yaml'\n" );
        descriptor( "kind: \"Application\"\nversion: \"1.0.1\"\n" );

        final BuildResult result = runner().withArguments( "jar" ).build();
        assertEquals( TaskOutcome.NO_SOURCE, result.task( ":" + TASK ).getOutcome() );
        assertEquals( TaskOutcome.SUCCESS, result.task( ":jar" ).getOutcome() );
    }

    /**
     * The jar checks the descriptor as it ended up in the archive: a file renamed into one is checked, and one packaged
     * outside the root is not.
     */
    @Test
    void descriptorInTheArchiveBuiltIsChecked()
        throws IOException
    {
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN +
            "jar { rename { it == 'descriptor.template' ? 'enonic.yaml' : it } }\n" );
        write( "src/main/resources/descriptor.template", "kind: \"Application\"\nversion: \"1.0.1\"\n" );

        final BuildResult result = runner().withArguments( "jar" ).buildAndFail();
        assertEquals( TaskOutcome.NO_SOURCE, result.task( ":" + TASK ).getOutcome() );
        assertEquals( TaskOutcome.FAILED, result.task( ":jar" ).getOutcome() );
        assertTrue( result.getOutput().contains( "enonic.yaml declares version [1.0.1] but the project version is [1.0.0-SNAPSHOT]" ),
                    result.getOutput() );
    }

    @Test
    void descriptorPackagedOutsideTheRootIsNotChecked()
        throws IOException
    {
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN +
            "sourceSets.main.resources.exclude 'enonic.yaml'\njar { from('src/main/resources/enonic.yaml') { into 'docs' } }\n" );
        descriptor( "kind: \"Application\"\nversion: \"1.0.1\"\n" );

        final BuildResult result = runner().withArguments( "jar" ).build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":jar" ).getOutcome() );
    }
}
