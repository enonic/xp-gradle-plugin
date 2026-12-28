package com.enonic.gradle.xp.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the descriptor declares and the build does not becomes the manifest of the jar, so these build the jar and read it.
 */
class ApplicationDescriptorDefaultsFunctionalTest
{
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

    private GradleRunner jar()
    {
        return GradleRunner.create().withProjectDir( projectDir ).withPluginClasspath().withArguments( "jar" );
    }

    private Manifest manifest()
        throws IOException
    {
        try (JarFile jar = new JarFile( new File( projectDir, "build/libs/myapp.jar" ) ))
        {
            return jar.getManifest();
        }
    }

    @Test
    void descriptorDeclaresWhatTheBuildLeavesOut()
        throws IOException
    {
        write( "gradle.properties", "xpVersion = 8.2.1\n" );
        descriptor( "kind: \"Application\"\nname: \"com.example.fromdescriptor\"\nversion: \"2.0.0-SNAPSHOT\"\nminSystemVersion: \"8.2.1\"\n" +
                        "maxSystemVersion: \"9.0.0\"\n" );

        final BuildResult result = jar().build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + AppPlugin.VERIFY_APPLICATION_DESCRIPTOR_TASK ).getOutcome() );
        final Manifest manifest = manifest();
        assertEquals( "com.example.fromdescriptor", manifest.getMainAttributes().getValue( "Bundle-SymbolicName" ) );
        assertEquals( "2.0.0.SNAPSHOT", manifest.getMainAttributes().getValue( "Bundle-Version" ) );
        assertEquals( "[8.2.1,9.0.0)", manifest.getMainAttributes().getValue( "X-System-Version" ) );
    }

    @Test
    void buildDeclaringTheValuesKeepsThem()
        throws IOException
    {
        write( "gradle.properties", "appName = com.example.myapp\nversion = 1.0.0\nxpVersion = 8.2.1\n" );
        descriptor( "kind: \"Application\"\nname: \"com.example.myapp\"\nversion: \"1.0.0\"\nminSystemVersion: \"8.2.0\"\n" );

        final BuildResult result = jar().build();
        assertEquals( TaskOutcome.SUCCESS, result.task( ":" + AppPlugin.VERIFY_APPLICATION_DESCRIPTOR_TASK ).getOutcome() );
        final Manifest manifest = manifest();
        assertEquals( "com.example.myapp", manifest.getMainAttributes().getValue( "Bundle-SymbolicName" ) );
        assertEquals( "1.0.0", manifest.getMainAttributes().getValue( "Bundle-Version" ) );
        // the range of the descriptor holds the XP version built against, so the manifest declares it
        assertEquals( "[8.2.0,9)", manifest.getMainAttributes().getValue( "X-System-Version" ) );
    }

    @Test
    void rangeSetInTheBuildIsNotReplaced()
        throws IOException
    {
        write( "gradle.properties", "xpVersion = 8.2.1\n" );
        write( "build.gradle", "plugins {\n    id 'com.enonic.xp.app'\n}\n" + TOOLCHAIN + "app { systemVersion = '[8.2,9)' }\n" );
        descriptor( "kind: \"Application\"\nminSystemVersion: \"8.2.1\"\n" );

        final BuildResult result = jar().buildAndFail();
        assertTrue( result.getOutput().contains( "declares minSystemVersion [8.2.1] but the system version range is [[8.2,9)]" ), result.getOutput() );
    }

    @Test
    void rangeTheBuildIsOutsideOfFails()
        throws IOException
    {
        write( "gradle.properties", "xpVersion = 8.2.1\n" );
        descriptor( "kind: \"Application\"\nminSystemVersion: \"8.3.0\"\n" );

        final BuildResult result = jar().buildAndFail();
        assertTrue( result.getOutput().contains( "declares minSystemVersion [8.3.0] but the system version range is [[8.2,9)]" ), result.getOutput() );
    }

    @Test
    void versionOfTheBuildWinsAndIsChecked()
        throws IOException
    {
        write( "gradle.properties", "version = 1.0.0\nxpVersion = 8.2.1\n" );
        descriptor( "kind: \"Application\"\nversion: \"2.0.0\"\n" );

        final BuildResult result = jar().buildAndFail();
        assertTrue( result.getOutput().contains( "enonic.yaml declares version [2.0.0] but the project version is [1.0.0]" ), result.getOutput() );
    }

    @Test
    void versionThatIsNotSemanticIsLeftToTheCheck()
        throws IOException
    {
        write( "gradle.properties", "xpVersion = 8.2.1\n" );
        descriptor( "kind: \"Application\"\nversion: \"2.0\"\n" );

        final BuildResult result = jar().buildAndFail();
        assertTrue( result.getOutput().contains( "declares version [2.0], which is not a semantic version" ), result.getOutput() );
    }

    @Test
    void configurationCacheSeesTheDescriptor()
        throws IOException
    {
        write( "gradle.properties", "xpVersion = 8.2.1\n" );
        descriptor( "kind: \"Application\"\nversion: \"2.0.0\"\n" );
        final GradleRunner runner = jar().withArguments( "jar", "--configuration-cache" );

        runner.build();
        assertEquals( "2.0.0", manifest().getMainAttributes().getValue( "Bundle-Version" ) );

        descriptor( "kind: \"Application\"\nversion: \"3.0.0\"\n" );
        final BuildResult result = runner.build();
        assertTrue( result.getOutput().contains( "Configuration cache entry stored" ), result.getOutput() );
        assertEquals( "3.0.0", manifest().getMainAttributes().getValue( "Bundle-Version" ) );
    }
}
