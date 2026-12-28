package com.enonic.gradle.xp.app;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationDescriptorVerifierTest
{
    private static ApplicationDescriptor descriptor( final String name, final String version, final String min, final String max )
    {
        return new ApplicationDescriptor( "enonic.yaml", name, version, min, max );
    }

    private static List<String> verify( final ApplicationDescriptor descriptor )
    {
        return ApplicationDescriptorVerifier.verify( descriptor, "com.example.myapp", "1.0.0-SNAPSHOT", "[8.2,9)" );
    }

    @Test
    void everythingAgrees()
    {
        assertEquals( List.of(), verify( descriptor( "com.example.myapp", "1.0.0-SNAPSHOT", "8.2.0", "9.0.0" ) ) );
    }

    @Test
    void fieldsTheDescriptorLeavesOutAreNotCompared()
    {
        assertEquals( List.of(), verify( descriptor( null, null, null, null ) ) );
        assertEquals( List.of(), verify( descriptor( null, null, "8.2.0", null ) ) );
        assertEquals( List.of(), verify( descriptor( null, null, null, "9.0.0" ) ) );
    }

    @Test
    void nameMustBeTheApplicationName()
    {
        final List<String> problems = verify( descriptor( "com.example.other", null, null, null ) );
        assertEquals( 2, problems.size(), problems.toString() );
        assertTrue( problems.get( 0 ).contains( "enonic.yaml declares name [com.example.other]" ), problems.get( 0 ) );
        assertTrue( problems.get( 0 ).contains( "[com.example.myapp]" ), problems.get( 0 ) );
        assertTrue( problems.get( 1 ).contains( "XP rejects" ), problems.get( 1 ) );
    }

    @Test
    void versionMustBeTheProjectVersion()
    {
        final List<String> problems = verify( descriptor( null, "1.0.1", null, null ) );
        assertEquals( 2, problems.size(), problems.toString() );
        assertTrue( problems.get( 0 ).contains( "declares version [1.0.1] but the project version is [1.0.0-SNAPSHOT] (Bundle-Version)" ),
                    problems.get( 0 ) );
    }

    @Test
    void versionIsComparedAsTheVersionOfABundle()
    {
        // the descriptor declares semantic versions, bnd writes the version of the project as the version of a bundle
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, "1.0.0-SNAPSHOT", null, null ), "a", "1.0.0.SNAPSHOT", null ) );
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, "1.2.0", null, null ), "a", "1.2", null ) );
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, "1.2.3-rc.1", null, null ), "a", "1.2.3.rc_1", null ) );
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, "1.2.3-rc.1", null, null ), "a", "1.2.3-rc-1", null ) );
        assertFalse( ApplicationDescriptorVerifier.verify( descriptor( null, "1.2.3-rc.1", null, null ), "a", "1.2.3-rc.2", null ).isEmpty() );
        assertFalse( ApplicationDescriptorVerifier.verify( descriptor( null, "1.2.3", null, null ), "a", "1.2.3-SNAPSHOT", null ).isEmpty() );
    }

    @Test
    void unspecifiedProjectVersionIsNotCompared()
    {
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, "1.0.0", null, null ), "a", "unspecified", null ) );
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, "1.0.0", null, null ), "a", null, null ) );
    }

    @Test
    void descriptorVersionsMustBeSemantic()
    {
        for ( final String version : new String[]{"1.0", "1.0.0.SNAPSHOT", "v1.0.0", "01.0.0"} )
        {
            final List<String> problems = ApplicationDescriptorVerifier.verify( descriptor( null, version, null, null ), "a", version, null );
            assertEquals( 2, problems.size(), problems.toString() );
            assertTrue( problems.get( 0 ).contains( "declares version [" + version + "], which is not a semantic version" ), problems.get( 0 ) );
        }
        final List<String> problems = ApplicationDescriptorVerifier.verify( descriptor( null, null, "8.2", "9" ), "a", null, "[8.2,9)" );
        assertEquals( 3, problems.size(), problems.toString() );
        assertTrue( problems.get( 0 ).contains( "minSystemVersion [8.2]" ), problems.get( 0 ) );
        assertTrue( problems.get( 1 ).contains( "maxSystemVersion [9]" ), problems.get( 1 ) );
    }

    @Test
    void systemVersionsMustBeTheBoundsOfTheRange()
    {
        // xpVersion 8.2.1 gives the range [8.2,9): XP reads 8.2.0 from it, not 8.2.1
        final List<String> min = verify( descriptor( null, null, "8.2.1", null ) );
        assertEquals( 2, min.size(), min.toString() );
        assertTrue( min.get( 0 ).contains( "declares minSystemVersion [8.2.1] but the system version range is [[8.2,9)]" ), min.get( 0 ) );
        assertTrue( min.get( 0 ).contains( "which declares minSystemVersion [8.2.0]" ), min.get( 0 ) );
        assertTrue( min.get( 0 ).contains( "app.systemVersion = \"[8.2.1,9.0.0)\"" ), min.get( 0 ) );

        final List<String> max = verify( descriptor( null, null, "8.2.0", "8.5.0" ) );
        assertEquals( 2, max.size(), max.toString() );
        assertTrue( max.get( 0 ).contains( "declares maxSystemVersion [8.5.0]" ), max.get( 0 ) );
        assertTrue( max.get( 0 ).contains( "app.systemVersion = \"[8.2.0,8.5.0)\"" ), max.get( 0 ) );

        // a range the build declares itself
        assertEquals( List.of(),
                      ApplicationDescriptorVerifier.verify( descriptor( null, null, "8.2.1", "8.5.0" ), "a", null, "[8.2.1,8.5.0)" ) );
        assertEquals( List.of(), ApplicationDescriptorVerifier.verify( descriptor( null, null, "8.0.0", "9.0.0" ), "a", null, "[8,9)" ) );
    }

    @Test
    void rangeBounds()
    {
        assertArrayEquals( new String[]{"8.2.0", "9.0.0"}, ApplicationDescriptorVerifier.rangeBounds( "[8.2,9)" ) );
        assertArrayEquals( new String[]{"8.2.1", "8.5.0"}, ApplicationDescriptorVerifier.rangeBounds( "[8.2.1,8.5.0)" ) );
        assertArrayEquals( new String[]{"8.0.0", "9.0.0"}, ApplicationDescriptorVerifier.rangeBounds( "[8,9)" ) );
        assertNull( ApplicationDescriptorVerifier.rangeBounds( null ) );
        assertNull( ApplicationDescriptorVerifier.rangeBounds( "8.2.0" ) );
        assertNull( ApplicationDescriptorVerifier.rangeBounds( "[8.2,9]" ) );
    }

    @Test
    void sameVersion()
    {
        assertTrue( ApplicationDescriptorVerifier.sameVersion( "1.2", "1.2.0" ) );
        assertTrue( ApplicationDescriptorVerifier.sameVersion( "1.2.3-SNAPSHOT", "1.2.3.SNAPSHOT" ) );
        assertTrue( ApplicationDescriptorVerifier.sameVersion( "1.2.3-rc.1+build.5", "1.2.3.rc_1_build_5" ) );
        assertFalse( ApplicationDescriptorVerifier.sameVersion( "1.2.3", "1.2.4" ) );
        assertFalse( ApplicationDescriptorVerifier.sameVersion( "1.2.3", "1.2.3-SNAPSHOT" ) );
        assertFalse( ApplicationDescriptorVerifier.sameVersion( "abc", "1.2.3" ) );
        assertTrue( ApplicationDescriptorVerifier.sameVersion( "abc", "abc" ) );
    }
}
