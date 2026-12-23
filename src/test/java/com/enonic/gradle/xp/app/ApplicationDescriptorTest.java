package com.enonic.gradle.xp.app;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationDescriptorTest
{
    @TempDir
    File resourcesDir;

    private void write( final String name, final String content )
        throws IOException
    {
        Files.writeString( new File( resourcesDir, name ).toPath(), content );
    }

    @Test
    void noDescriptor()
    {
        assertTrue( ApplicationDescriptor.read( resourcesDir ).isEmpty() );
        assertTrue( ApplicationDescriptor.read( new File( resourcesDir, "missing" ) ).isEmpty() );
    }

    @Test
    void allFields()
        throws IOException
    {
        write( "enonic.yaml", "kind: \"Application\"\nname: \"com.example.myapp\"\nversion: \"1.0.0-SNAPSHOT\"\n" +
            "minSystemVersion: \"8.2.0\"\nmaxSystemVersion: \"9.0.0\"\ntitle: \"My app\"\nvendorName: \"Enonic AS\"\n" );

        final ApplicationDescriptor descriptor = ApplicationDescriptor.read( resourcesDir ).orElseThrow();
        assertEquals( "enonic.yaml", descriptor.fileName );
        assertEquals( "com.example.myapp", descriptor.name );
        assertEquals( "1.0.0-SNAPSHOT", descriptor.version );
        assertEquals( "8.2.0", descriptor.minSystemVersion );
        assertEquals( "9.0.0", descriptor.maxSystemVersion );
    }

    @Test
    void fieldsLeftOut()
        throws IOException
    {
        write( "enonic.yml", "kind: Application\ntitle: My app\nversion: \"\"\n" );

        final ApplicationDescriptor descriptor = ApplicationDescriptor.read( resourcesDir ).orElseThrow();
        assertEquals( "enonic.yml", descriptor.fileName );
        assertNull( descriptor.name );
        assertNull( descriptor.version );
        assertNull( descriptor.minSystemVersion );
        assertNull( descriptor.maxSystemVersion );
    }

    @Test
    void emptyDescriptor()
        throws IOException
    {
        write( "application.yaml", "# nothing yet\n" );

        final ApplicationDescriptor descriptor = ApplicationDescriptor.read( resourcesDir ).orElseThrow();
        assertEquals( "application.yaml", descriptor.fileName );
        assertNull( descriptor.name );
    }

    @Test
    void firstOfTheFilesXpLooksForWins()
        throws IOException
    {
        write( "application.yaml", "name: legacy\n" );
        write( "enonic.yml", "name: yml\n" );
        write( "enonic.yaml", "name: yaml\n" );

        final Optional<ApplicationDescriptor> descriptor = ApplicationDescriptor.read( resourcesDir );
        assertEquals( "yaml", descriptor.orElseThrow().name );
    }

    @Test
    void unquotedNumberIsReadAsWritten()
        throws IOException
    {
        // a version without quotes: YAML reads 1.2 as a number, the check sees what the file says
        write( "enonic.yaml", "version: 1.2\n" );
        assertEquals( "1.2", ApplicationDescriptor.read( resourcesDir ).orElseThrow().version );
    }

    @Test
    void notAMapping()
        throws IOException
    {
        write( "enonic.yaml", "- a\n- b\n" );
        final IllegalArgumentException e = assertThrows( IllegalArgumentException.class, () -> ApplicationDescriptor.read( resourcesDir ) );
        assertTrue( e.getMessage().contains( "enonic.yaml must be a YAML mapping" ), e.getMessage() );
    }

    @Test
    void fieldNotAString()
        throws IOException
    {
        write( "enonic.yaml", "version:\n  major: 1\n" );
        final IllegalArgumentException e = assertThrows( IllegalArgumentException.class, () -> ApplicationDescriptor.read( resourcesDir ) );
        assertTrue( e.getMessage().contains( "Field version of application descriptor enonic.yaml must be a string" ), e.getMessage() );
    }

    @Test
    void invalidYaml()
        throws IOException
    {
        write( "enonic.yaml", "name: [unclosed\n" );
        final IllegalArgumentException e = assertThrows( IllegalArgumentException.class, () -> ApplicationDescriptor.read( resourcesDir ) );
        assertTrue( e.getMessage().contains( "Cannot parse application descriptor enonic.yaml" ), e.getMessage() );
    }

    private static ApplicationDescriptor descriptor( final String min, final String max )
    {
        return new ApplicationDescriptor( "enonic.yaml", null, null, min, max );
    }

    @Test
    void systemVersionRangeOfTheDescriptorNarrowsTheOneOfTheBuild()
    {
        // 8.2.1 is built as [8.2,9): the descriptor may declare any range inside it that holds 8.2.1
        assertEquals( Optional.of( "[8.2.1,9.0.0)" ), descriptor( "8.2.1", "9.0.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.of( "[8.2.0,8.5.0)" ), descriptor( "8.2.0", "8.5.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.of( "[8.2.1,9.0.0)" ), descriptor( "8.2.1", "9.0.0" ).systemVersionRange( XpVersion.parse( "8.2.1-SNAPSHOT" ) ) );
        // the next major version bounds it when maxSystemVersion is left out
        assertEquals( Optional.of( "[8.2.1,9)" ), descriptor( "8.2.1", null ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        // a range set in the build is narrowed the same way
        assertEquals( Optional.of( "[8.1.0,9.0.0)" ), descriptor( "8.1.0", "9.0.0" ).systemVersionRange( XpVersion.parse( "[8.1,9)" ) ) );
    }

    @Test
    void systemVersionRangeTheBuildIsOutsideOfIsNotDeclared()
    {
        // the build is below the lower bound
        assertEquals( Optional.empty(), descriptor( "8.3.0", "9.0.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        // the build is at the upper bound, which is open
        assertEquals( Optional.empty(), descriptor( "8.2.0", "8.2.1" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.empty(), descriptor( "8.2.0", null ).systemVersionRange( XpVersion.parse( "9.0.0" ) ) );
    }

    @Test
    void systemVersionRangeWiderThanTheOneOfTheBuildIsNotDeclared()
    {
        // 8.2.1 is built as [8.2,9): an older minimum or a newer major version is outside it
        assertEquals( Optional.empty(), descriptor( "8.1.0", "9.0.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.empty(), descriptor( "8.2.0", "10.0.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
    }

    @Test
    void systemVersionRangeNeedsPlainVersions()
    {
        assertEquals( Optional.empty(), descriptor( null, "9.0.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.empty(), descriptor( "8.2", null ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.empty(), descriptor( "8.2.0-SNAPSHOT", null ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.empty(), descriptor( "8.2.0", "9.0" ).systemVersionRange( XpVersion.parse( "8.2.1" ) ) );
        assertEquals( Optional.empty(), descriptor( "8.2.0", "9.0.0" ).systemVersionRange( XpVersion.parse( "oops" ) ) );
    }

    @Test
    void literalFieldsLeaveOutPlaceholders()
    {
        final ApplicationDescriptor descriptor =
            new ApplicationDescriptor( "enonic.yaml", "com.example.myapp", "${version}", "@minSystemVersion@", "{{max}}" ).literalFields();
        assertEquals( "com.example.myapp", descriptor.name );
        assertNull( descriptor.version );
        assertNull( descriptor.minSystemVersion );
        assertNull( descriptor.maxSystemVersion );
    }
}
