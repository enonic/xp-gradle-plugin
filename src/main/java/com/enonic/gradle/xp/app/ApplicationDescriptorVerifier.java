package com.enonic.gradle.xp.app;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks that what the application descriptor declares agrees with what the manifest of the bundle will declare, the way XP checks
 * it when the application is installed: a field is compared only when both declare it, and XP rejects the application when they
 * disagree. Versions are compared as versions of a bundle, so {@code 1.0.0-SNAPSHOT} is {@code 1.0.0.SNAPSHOT} and {@code 1.2} is
 * {@code 1.2.0}; the system version bounds come from the {@code X-System-Version} range the way XP reads them, so a range
 * {@code [8.2,9)} declares {@code minSystemVersion} {@code 8.2.0} and {@code maxSystemVersion} {@code 9.0.0}.
 */
final class ApplicationDescriptorVerifier
{
    private static final Pattern VERSION = Pattern.compile( "(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:[.\\-+](.*))?" );

    private static final Pattern RANGE = Pattern.compile( "\\[([0-9.]+),([0-9.]+)\\)" );

    private static final String UNSPECIFIED_VERSION = "unspecified";

    private ApplicationDescriptorVerifier()
    {
    }

    /**
     * @param descriptor         the descriptor shipped with the application
     * @param applicationName    the {@code Bundle-SymbolicName} of the manifest, {@code app.name}
     * @param bundleVersion      the {@code Bundle-Version} of the manifest, the version of the project unless an instruction sets it
     * @param systemVersionRange the {@code X-System-Version} of the manifest, {@code app.systemVersion} as a range
     * @return what disagrees, one message a field; empty when nothing does
     */
    static List<String> verify( final ApplicationDescriptor descriptor, final String applicationName, final String bundleVersion,
                                final String systemVersionRange )
    {
        final List<String> problems = new ArrayList<>();
        final String file = descriptor.fileName;

        if ( descriptor.name != null && applicationName != null && !descriptor.name.equals( applicationName ) )
        {
            problems.add( String.format( "%s declares name [%s] but the application name is [%s] (app.name, Bundle-SymbolicName)", file,
                                         descriptor.name, applicationName ) );
        }

        checkSemantic( problems, file, "version", descriptor.version );
        if ( descriptor.version != null && isSpecified( bundleVersion ) && !sameVersion( descriptor.version, bundleVersion ) )
        {
            problems.add( String.format( "%s declares version [%s] but the project version is [%s] (Bundle-Version)", file,
                                         descriptor.version, bundleVersion ) );
        }

        checkSemantic( problems, file, "minSystemVersion", descriptor.minSystemVersion );
        checkSemantic( problems, file, "maxSystemVersion", descriptor.maxSystemVersion );
        final String[] bounds = rangeBounds( systemVersionRange );
        if ( bounds != null )
        {
            checkSystemVersion( problems, file, "minSystemVersion", descriptor.minSystemVersion, bounds[0], systemVersionRange,
                                descriptor.maxSystemVersion != null ? descriptor.maxSystemVersion : bounds[1] );
            checkSystemVersion( problems, file, "maxSystemVersion", descriptor.maxSystemVersion, bounds[1], systemVersionRange,
                                descriptor.minSystemVersion != null ? descriptor.minSystemVersion : bounds[0] );
        }

        if ( !problems.isEmpty() )
        {
            problems.add( "XP rejects an application whose descriptor and manifest disagree. " +
                              "Make the values the same, or leave the field out of " + file + " to declare it in the build only." );
        }
        return problems;
    }

    private static void checkSemantic( final List<String> problems, final String file, final String field, final String value )
    {
        if ( value != null && !XpVersion.isSemanticVersion( value ) )
        {
            problems.add( String.format( "%s declares %s [%s], which is not a semantic version (major.minor.patch[-prerelease][+build])",
                                         file, field, value ) );
        }
    }

    private static void checkSystemVersion( final List<String> problems, final String file, final String field, final String declared,
                                            final String bound, final String range, final String otherBound )
    {
        if ( declared == null || bound == null || !XpVersion.isSemanticVersion( declared ) || sameVersion( declared, bound ) )
        {
            return;
        }
        final String suggested = "minSystemVersion".equals( field ) ? "[" + declared + "," + otherBound + ")" : "[" + otherBound + "," + declared + ")";
        problems.add( String.format( "%s declares %s [%s] but the system version range is [%s] (app.systemVersion, X-System-Version), " +
                                         "which declares %s [%s]. Set app.systemVersion = \"%s\" to declare the same range in the build",
                                     file, field, declared, range, field, bound, suggested ) );
    }

    private static boolean isSpecified( final String version )
    {
        return version != null && !version.isEmpty() && !UNSPECIFIED_VERSION.equals( version );
    }

    /**
     * The bounds of an {@code X-System-Version} range the way XP reads them: the closed left bound is {@code minSystemVersion}, the
     * open right bound {@code maxSystemVersion}, each as {@code major.minor.patch}.
     *
     * @return {min, max}, {@code null} when the value is not such a range
     */
    static String[] rangeBounds( final String range )
    {
        if ( range == null )
        {
            return null;
        }
        final Matcher matcher = RANGE.matcher( range.trim() );
        if ( !matcher.matches() )
        {
            return null;
        }
        final String min = complete( matcher.group( 1 ) );
        final String max = complete( matcher.group( 2 ) );
        return min == null || max == null ? null : new String[]{min, max};
    }

    private static String complete( final String version )
    {
        final Matcher matcher = VERSION.matcher( version );
        if ( !matcher.matches() || matcher.group( 4 ) != null )
        {
            return null;
        }
        return part( matcher, 1 ) + "." + part( matcher, 2 ) + "." + part( matcher, 3 );
    }

    private static String part( final Matcher matcher, final int group )
    {
        final String value = matcher.group( group );
        return value == null ? "0" : String.valueOf( Long.parseLong( value ) );
    }

    /**
     * {@code true} when the two are the same version of a bundle: {@code major.minor.micro} compared as numbers, a missing part
     * being {@code 0}, and the qualifiers compared by their letters and digits alone, since the build tools disagree on how the
     * separators of a pre-release end up in the qualifier ({@code rc.1} as {@code rc_1}, {@code rc-1} or {@code rc1}).
     */
    static boolean sameVersion( final String a, final String b )
    {
        final Matcher ma = VERSION.matcher( a.trim() );
        final Matcher mb = VERSION.matcher( b.trim() );
        if ( !ma.matches() || !mb.matches() )
        {
            return a.trim().equals( b.trim() );
        }
        for ( int group = 1; group <= 3; group++ )
        {
            if ( !part( ma, group ).equals( part( mb, group ) ) )
            {
                return false;
            }
        }
        return qualifier( ma ).equals( qualifier( mb ) );
    }

    private static String qualifier( final Matcher matcher )
    {
        final String value = matcher.group( 4 );
        return value == null ? "" : value.replaceAll( "[^0-9A-Za-z]", "" );
    }
}
