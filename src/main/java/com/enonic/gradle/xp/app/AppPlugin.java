package com.enonic.gradle.xp.app;

import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gradle.api.Action;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.Configuration;
import org.gradle.api.file.FileTree;
import org.gradle.api.plugins.JavaPlugin;
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.bundling.Jar;

import aQute.bnd.gradle.BndBuilderPlugin;

import com.enonic.gradle.xp.BasePlugin;
import com.enonic.gradle.xp.XpExtension;

public final class AppPlugin
    implements Plugin<Project>
{
    static final String VERIFY_APPLICATION_DESCRIPTOR_TASK = "verifyApplicationDescriptor";

    private Project project;

    private XpExtension ext;

    private AppExtension appExt;

    @Override
    public void apply( final Project project )
    {
        this.project = project;

        this.project.getPlugins().apply( BasePlugin.class );
        this.project.getPlugins().apply( JavaPlugin.class );
        this.project.getPlugins().apply( BndBuilderPlugin.class );

        this.ext = XpExtension.get( this.project );
        this.appExt = AppExtension.create( this.project );
        this.appExt.getSystemVersion().convention( this.ext.getVersion() );

        // An application runs on exactly one engine, so it is tested on exactly that one — the same
        // value that becomes its X-Script-Engine header. Left unset it stays empty rather than
        // guessing, which keeps `test` on whatever the XP version being built against defaults to.
        this.ext.getScriptEngines()
            .convention( this.appExt.getScriptEngine().map( List::of ).orElse( List.of() ) );

        this.project.afterEvaluate( this::afterEvaluate );

        addLibraryConfig();
        addWebJarConfig();
        applyDeployTask();
    }

    private void afterEvaluate( final Project project )
    {
        final Optional<ApplicationDescriptor> descriptor = applyDescriptorDefaults();
        final XpVersion xpVersion = getXpVersion();
        ensureCorrectXpVersion( xpVersion );
        // the manifest declares the range of the descriptor when the descriptor narrows the one of the build
        final String systemVersionRange =
            descriptor.flatMap( d -> d.systemVersionRange( xpVersion ) ).orElse( xpVersion.range );

        final boolean hasSourcePaths = new BundleConfigurator( project ).configure( this.appExt, xpVersion, systemVersionRange );
        applyVerifyApplicationDescriptorTask( systemVersionRange );

        if ( !appExt.getKeepArchiveFileName().get() )
        {
            skipJarVersion();
        }
        if ( !appExt.getAllowDevSourcePathsPublishing().get() && hasSourcePaths )
        {
            preventSourcePathsPublishing();
        }

        if ( appExt.getCreateDefaultDevTask().get() )
        {
            applyDevTask();
        }
    }

    /**
     * What the application descriptor in the sources declares becomes the default of the build: the name of the application
     * and the version of the project. A value the build declares too stays as the build declares it, and the check of the
     * descriptor fails the build when the two disagree. A value a build step fills in ({@code name: "${name}"}) is no default: it
     * is not a name yet.
     *
     * @return the descriptor, for the system version range it may declare
     */
    private Optional<ApplicationDescriptor> applyDescriptorDefaults()
    {
        final Optional<ApplicationDescriptor> descriptor = readSourceDescriptor().map( ApplicationDescriptor::literalFields );
        descriptor.ifPresent( d -> {
            if ( d.name != null )
            {
                appExt.descriptorName( d.name );
            }
            if ( Project.DEFAULT_VERSION.equals( String.valueOf( project.getVersion() ) ) && XpVersion.isSemanticVersion( d.version ) )
            {
                project.setVersion( d.version );
            }
        } );
        return descriptor;
    }

    /**
     * The tasks the given one depends on, through any number of tasks, the check of the descriptor left out.
     */
    private static Set<Task> tasksBefore( final Task task )
    {
        final Set<Task> seen = new LinkedHashSet<>();
        final Deque<Task> pending = new ArrayDeque<>( task.getTaskDependencies().getDependencies( task ) );
        while ( !pending.isEmpty() )
        {
            final Task dependency = pending.pop();
            if ( VERIFY_APPLICATION_DESCRIPTOR_TASK.equals( dependency.getName() ) || !seen.add( dependency ) )
            {
                continue;
            }
            pending.addAll( dependency.getTaskDependencies().getDependencies( dependency ) );
        }
        return seen;
    }

    private String bundleVersion()
    {
        return appExt.getInstructions().getOrDefault( "Bundle-Version", String.valueOf( project.getVersion() ) );
    }

    private XpVersion getXpVersion()
    {
        final String version = appExt.getSystemVersion().map( String::trim ).orElse( "" ).get();
        final XpVersion xpVersion = XpVersion.parse( version );
        if ( !xpVersion.valid )
        {
            throw new IllegalArgumentException( "Invalid XP system version: systemVersion = '" + version + "'" );
        }
        return xpVersion;
    }

    private void applyDeployTask()
    {
        project.getTasks().register( "deploy", DeployTask.class, task -> {
            task.getHomeDir().set( ext.getHomeDir() );
            task.getFrom().set( project.getTasks().named( "jar", Jar.class ).flatMap( Jar::getArchiveFile ) );
        } );
    }

    /**
     * The descriptor is checked against the manifest twice: the one in the sources by the {@code verifyApplicationDescriptor}
     * task, which {@code jar} depends on and every other task {@code jar} waits for runs after, so a descriptor that disagrees
     * fails the build before the slow steps (an npm build, say); and the one in the jar built, which a build step may have
     * written, renamed or filled in, by {@code jar} itself once it has built the archive.
     */
    private void applyVerifyApplicationDescriptorTask( final String systemVersionRange )
    {
        final String applicationName = appExt.getName().get();
        final String bundleVersion = bundleVersion();
        final FileTree sourceDescriptors = sourceDescriptorCandidates();
        final TaskProvider<VerifyApplicationDescriptorTask> verify =
            project.getTasks().register( VERIFY_APPLICATION_DESCRIPTOR_TASK, VerifyApplicationDescriptorTask.class, task -> {
                task.getDescriptorFiles().from( sourceDescriptors );
                task.getApplicationName().set( applicationName );
                task.getBundleVersion().set( bundleVersion );
                task.getSystemVersionRange().set( systemVersionRange );
            } );
        final Jar jar = (Jar) project.getTasks().getByName( "jar" );
        // every task the jar waits for, not only the direct ones: a build running tasks in parallel starts any of them otherwise
        tasksBefore( jar ).forEach( task -> task.mustRunAfter( verify ) );
        jar.dependsOn( verify );
        // after the actions of the bnd plugin, which build the archive: the descriptor in it is the one XP reads
        jar.doLast( new VerifyPackagedApplicationDescriptor( applicationName, bundleVersion, systemVersionRange ) );
    }

    /**
     * Checks the descriptor at the root of the jar built, the one XP reads: whatever the build renamed, filtered or added to the
     * archive is checked as it ended up there. A class rather than a lambda, so the configuration cache stores it.
     */
    static final class VerifyPackagedApplicationDescriptor
        implements Action<Task>
    {
        private final String applicationName;

        private final String bundleVersion;

        private final String systemVersionRange;

        VerifyPackagedApplicationDescriptor( final String applicationName, final String bundleVersion, final String systemVersionRange )
        {
            this.applicationName = applicationName;
            this.bundleVersion = bundleVersion;
            this.systemVersionRange = systemVersionRange;
        }

        @Override
        public void execute( final Task task )
        {
            final File archive = ( (Jar) task ).getArchiveFile().get().getAsFile();
            ApplicationDescriptor.readArchive( archive )
                .ifPresent( descriptor -> VerifyApplicationDescriptorTask.verify( descriptor, applicationName, bundleVersion, systemVersionRange ) );
        }
    }

    /**
     * The files that may be the descriptor in the sources: the resources of the main source set named as
     * {@link ApplicationDescriptor#PATHS}, the ones the source set includes.
     */
    private FileTree sourceDescriptorCandidates()
    {
        final SourceSetContainer sourceSets = project.getExtensions().getByType( SourceSetContainer.class );
        return sourceSets.getByName( "main" ).getResources().matching( filter -> filter.include( ApplicationDescriptor.PATHS ) );
    }

    /**
     * The descriptor among the resources of the main source set, read as it is in the sources: the one the build is configured
     * from. The one the jar packages may differ ({@code processResources} expanding it, say), and that one is the one checked.
     * A descriptor that cannot be read is no descriptor here: the {@code verifyApplicationDescriptor} task reports it, so a
     * build not making the jar (cleaning, listing tasks) goes on.
     */
    private Optional<ApplicationDescriptor> readSourceDescriptor()
    {
        try
        {
            // read through a provider, so the configuration cache sees the descriptor as an input
            return ApplicationDescriptor.read( sourceDescriptorCandidates().getFiles(), file -> project.getProviders()
                .fileContents( project.getObjects().fileProperty().fileValue( file ) )
                .getAsText()
                .get() );
        }
        catch ( IllegalArgumentException e )
        {
            return Optional.empty();
        }
    }

    private void applyDevTask()
    {
        project.getTasks()
            .register( "dev", DevTask.class,
                       task -> task.getContinuousTaskName().set( appExt.getContinuousTaskName().map( project::absoluteProjectPath ) ) );
    }

    private void addLibraryConfig()
    {
        final Configuration libConfig = project.getConfigurations().create( "include", conf -> conf.setTransitive( true ) );
        project.getConfigurations().getByName( "implementation" ).extendsFrom( libConfig );
    }

    private void addWebJarConfig()
    {
        project.getConfigurations().create( "webjar", conf -> conf.setTransitive( true ) );
    }

    void skipJarVersion()
    {
        final Jar jar = (Jar) project.getTasks().getByName( "jar" );
        final String base = jar.getArchiveBaseName().getOrElse( "" );
        final String appendix = jar.getArchiveAppendix().getOrElse( "" );
        final String classifier = jar.getArchiveClassifier().getOrElse( "" );
        final String ext = jar.getArchiveExtension().getOrElse( "" );
        final String jarWithoutExt =
            Stream.of( base, appendix, classifier ).filter( Predicate.not( String::isEmpty ) ).collect( Collectors.joining( "-" ) );
        jar.getArchiveFileName().set( String.join( ".", jarWithoutExt, ext ) );
    }

    private void preventSourcePathsPublishing()
    {
        project.getTasks().withType( PublishToMavenRepository.class ).all( task -> task.doFirst( t -> {
            throw new IllegalStateException(
                "Application has non-empty X-Source-Paths. Build application without -Penv=dev property for publishing." );
        } ) );
    }

    static void ensureCorrectXpVersion( final XpVersion xpVersion )
    {
        if ( xpVersion.major < 8 )
        {
            throw new IllegalStateException( "XP below version 8.0 are not supported" );
        }
    }
}
