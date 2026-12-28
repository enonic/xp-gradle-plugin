package com.enonic.gradle.xp.app;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * What the application descriptor ({@code enonic.yaml}) declares of the fields the manifest of the bundle declares too. XP reads
 * the first of {@link #PATHS} it finds at the root of the jar, and rejects the application when the two disagree.
 */
final class ApplicationDescriptor
{
    /**
     * The descriptor file names XP looks for, in order of preference.
     */
    static final List<String> PATHS = List.of( "enonic.yaml", "enonic.yml", "application.yaml", "application.yml" );

    private static final Pattern PLAIN_VERSION = Pattern.compile( "(\\d+)\\.(\\d+)\\.(\\d+)" );

    final String fileName;

    final String name;

    final String version;

    final String minSystemVersion;

    final String maxSystemVersion;

    ApplicationDescriptor( final String fileName, final String name, final String version, final String minSystemVersion,
                           final String maxSystemVersion )
    {
        this.fileName = fileName;
        this.name = name;
        this.version = version;
        this.minSystemVersion = minSystemVersion;
        this.maxSystemVersion = maxSystemVersion;
    }

    /**
     * The descriptor among the resources at the root of the given directory, empty when there is none.
     *
     * @throws IllegalArgumentException when the descriptor is not a YAML mapping, or a field compared is not a string
     */
    static Optional<ApplicationDescriptor> read( final File resourcesDir )
    {
        return read( PATHS.stream().map( path -> new File( resourcesDir, path ) ).toList() );
    }

    /**
     * The descriptor among the given files, the ones that end up at the root of the jar: the first of {@link #PATHS} by name, the
     * way XP picks it. Empty when none of the files is a descriptor.
     *
     * @throws IllegalArgumentException when the descriptor is not a YAML mapping, or a field compared is not a string
     */
    static Optional<ApplicationDescriptor> read( final Collection<File> files )
    {
        return read( files, ApplicationDescriptor::readText );
    }

    /**
     * As {@link #read(Collection)}, with the text of the descriptor read through the given function: a build reading the
     * descriptor while configuring passes one Gradle tracks as an input of the configuration.
     */
    static Optional<ApplicationDescriptor> read( final Collection<File> files, final Function<File, String> contents )
    {
        return files.stream()
            .filter( File::isFile )
            .filter( file -> PATHS.contains( file.getName() ) )
            .min( Comparator.comparingInt( file -> PATHS.indexOf( file.getName() ) ) )
            .map( file -> parse( file.getName(), contents.apply( file ) ) );
    }

    /**
     * The descriptor at the root of the given archive, the way XP reads it from the jar of the application: the first of
     * {@link #PATHS} among its entries. Empty when the archive holds none.
     *
     * @throws IllegalArgumentException when the descriptor is not a YAML mapping, or a field compared is not a string
     */
    static Optional<ApplicationDescriptor> readArchive( final File archive )
    {
        try (ZipFile zip = new ZipFile( archive ))
        {
            for ( final String path : PATHS )
            {
                final ZipEntry entry = zip.getEntry( path );
                if ( entry != null && !entry.isDirectory() )
                {
                    try (InputStream in = zip.getInputStream( entry ))
                    {
                        return Optional.of( parse( path, new String( in.readAllBytes(), StandardCharsets.UTF_8 ) ) );
                    }
                }
            }
            return Optional.empty();
        }
        catch ( IOException e )
        {
            throw new UncheckedIOException( "Cannot read application descriptor from " + archive, e );
        }
    }

    private static String readText( final File file )
    {
        try
        {
            return Files.readString( file.toPath() );
        }
        catch ( IOException e )
        {
            throw new UncheckedIOException( "Cannot read application descriptor " + file, e );
        }
    }

    static ApplicationDescriptor parse( final File file )
    {
        return parse( file.getName(), readText( file ) );
    }

    static ApplicationDescriptor parse( final String fileName, final String text )
    {
        final Object root;
        try
        {
            root = new Yaml( new SafeConstructor( new LoaderOptions() ) ).load( text );
        }
        catch ( RuntimeException e )
        {
            throw new IllegalArgumentException( "Cannot parse application descriptor " + fileName + ": " + e.getMessage(), e );
        }

        if ( root == null )
        {
            return new ApplicationDescriptor( fileName, null, null, null, null );
        }
        if ( !( root instanceof Map ) )
        {
            throw new IllegalArgumentException( "Application descriptor " + fileName + " must be a YAML mapping" );
        }
        final Map<?, ?> fields = (Map<?, ?>) root;
        return new ApplicationDescriptor( fileName, scalar( fileName, fields, "name" ), scalar( fileName, fields, "version" ),
                                          scalar( fileName, fields, "minSystemVersion" ), scalar( fileName, fields, "maxSystemVersion" ) );
    }

    /**
     * This descriptor with the fields a build step fills in left out: a value with a placeholder ({@code ${version}},
     * {@code @version@}) is not what the jar packages, so it is not checked before that step runs.
     */
    ApplicationDescriptor literalFields()
    {
        return new ApplicationDescriptor( this.fileName, literal( this.name ), literal( this.version ), literal( this.minSystemVersion ),
                                          literal( this.maxSystemVersion ) );
    }

    private static String literal( final String value )
    {
        return value == null || value.contains( "$" ) || value.contains( "@" ) || value.contains( "{" ) ? null : value;
    }

    /**
     * The {@code X-System-Version} range this descriptor declares, {@code [minSystemVersion,maxSystemVersion)}, for a build
     * against the given XP version: empty unless the descriptor declares a plain {@code minSystemVersion} and a plain
     * {@code maxSystemVersion} (the next major version when left out) that narrow the range of the build and hold the version
     * built against. A descriptor cannot widen that range, as the application is compiled against the version, and its
     * libraries resolved within the range; the check of the descriptor reports such a range instead.
     */
    Optional<String> systemVersionRange( final XpVersion builtAgainst )
    {
        final long[] min = plainVersion( this.minSystemVersion );
        final String[] buildBounds = ApplicationDescriptorVerifier.rangeBounds( builtAgainst.range );
        if ( min == null || !builtAgainst.valid || buildBounds == null )
        {
            return Optional.empty();
        }
        final String maxDeclared = this.maxSystemVersion == null ? String.valueOf( min[0] + 1 ) : this.maxSystemVersion;
        final long[] max = this.maxSystemVersion == null ? new long[]{min[0] + 1, 0, 0} : plainVersion( this.maxSystemVersion );
        final long[] buildMin = plainVersion( buildBounds[0] );
        final long[] buildMax = plainVersion( buildBounds[1] );
        if ( max == null || buildMin == null || buildMax == null )
        {
            return Optional.empty();
        }
        final long[] built = {builtAgainst.major, builtAgainst.minor, builtAgainst.patch};
        if ( compare( buildMin, min ) > 0 || compare( min, built ) > 0 || compare( built, max ) >= 0 || compare( max, buildMax ) > 0 )
        {
            return Optional.empty();
        }
        return Optional.of( "[" + this.minSystemVersion + "," + maxDeclared + ")" );
    }

    private static long[] plainVersion( final String version )
    {
        if ( version == null )
        {
            return null;
        }
        final Matcher matcher = PLAIN_VERSION.matcher( version );
        if ( !matcher.matches() )
        {
            return null;
        }
        return new long[]{Long.parseLong( matcher.group( 1 ) ), Long.parseLong( matcher.group( 2 ) ), Long.parseLong( matcher.group( 3 ) )};
    }

    private static int compare( final long[] a, final long[] b )
    {
        for ( int i = 0; i < 3; i++ )
        {
            final int result = Long.compare( a[i], b[i] );
            if ( result != 0 )
            {
                return result;
            }
        }
        return 0;
    }

    // a version written without quotes may be read as a number (version: 1.2) and is compared as written then
    private static String scalar( final String fileName, final Map<?, ?> fields, final String key )
    {
        final Object value = fields.get( key );
        if ( value == null )
        {
            return null;
        }
        if ( value instanceof Map || value instanceof List )
        {
            throw new IllegalArgumentException( "Field " + key + " of application descriptor " + fileName + " must be a string" );
        }
        final String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }
}
