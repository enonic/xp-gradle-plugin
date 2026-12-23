package com.enonic.gradle.xp.app;

import java.util.List;

import javax.inject.Inject;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SkipWhenEmpty;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

/**
 * Checks the application descriptor ({@code enonic.yaml}) in the sources against the manifest the build declares: XP rejects
 * an application whose descriptor declares another {@code name}, {@code version}, {@code minSystemVersion} or
 * {@code maxSystemVersion} than its manifest, so the build fails first, before the other tasks the jar waits for. A value a
 * build step fills in ({@code version: "${version}"}) is checked when the jar is built, among the files it packages, as is a
 * descriptor another task writes. Skipped when the sources hold no descriptor.
 */
@DisableCachingByDefault(because = "Verification only, cheaper to run than to cache")
public class VerifyApplicationDescriptorTask
    extends DefaultTask
{
    private final ConfigurableFileCollection descriptorFiles;

    private final Property<String> applicationName;

    private final Property<String> bundleVersion;

    private final Property<String> systemVersionRange;

    /**
     * Created by Gradle for the {@code verifyApplicationDescriptor} task the app plugin registers.
     *
     * @param objects the object factory of the project
     */
    @Inject
    public VerifyApplicationDescriptorTask( final ObjectFactory objects )
    {
        this.descriptorFiles = objects.fileCollection();
        this.applicationName = objects.property( String.class );
        this.bundleVersion = objects.property( String.class );
        this.systemVersionRange = objects.property( String.class );
        setGroup( "Verification" );
        setDescription( "Verifies that the application descriptor (enonic.yaml) agrees with the manifest of the application." );
    }

    /**
     * The files that may be the descriptor: those among the resources of the sources named as {@link ApplicationDescriptor#PATHS}.
     *
     * @return the candidate descriptor files
     */
    @InputFiles
    @SkipWhenEmpty
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public ConfigurableFileCollection getDescriptorFiles()
    {
        return descriptorFiles;
    }

    /**
     * The name of the application, what the descriptor's {@code name} must be.
     *
     * @return the {@code Bundle-SymbolicName} of the manifest, {@code app.name}
     */
    @Input
    public Property<String> getApplicationName()
    {
        return applicationName;
    }

    /**
     * The version of the application, what the descriptor's {@code version} must be.
     *
     * @return the {@code Bundle-Version} of the manifest, the version of the project unless an instruction sets it
     */
    @Input
    @Optional
    public Property<String> getBundleVersion()
    {
        return bundleVersion;
    }

    /**
     * The system version range of the application, whose bounds the descriptor's {@code minSystemVersion} and
     * {@code maxSystemVersion} must be.
     *
     * @return the {@code X-System-Version} of the manifest, {@code app.systemVersion} as a range
     */
    @Input
    @Optional
    public Property<String> getSystemVersionRange()
    {
        return systemVersionRange;
    }

    /**
     * Fails the build when the descriptor and the manifest disagree.
     */
    @TaskAction
    public void verify()
    {
        ApplicationDescriptor.read( descriptorFiles.getFiles() )
            .map( ApplicationDescriptor::literalFields )
            .ifPresent( descriptor -> verify( descriptor, applicationName.get(), bundleVersion.getOrNull(), systemVersionRange.getOrNull() ) );
    }

    /**
     * Fails the build when the descriptor and the manifest disagree.
     *
     * @param descriptor         the descriptor
     * @param applicationName    the {@code Bundle-SymbolicName} of the manifest
     * @param bundleVersion      the {@code Bundle-Version} of the manifest
     * @param systemVersionRange the {@code X-System-Version} of the manifest
     * @throws GradleException naming the file, the fields and both values
     */
    static void verify( final ApplicationDescriptor descriptor, final String applicationName, final String bundleVersion,
                        final String systemVersionRange )
    {
        final List<String> problems = ApplicationDescriptorVerifier.verify( descriptor, applicationName, bundleVersion, systemVersionRange );
        if ( !problems.isEmpty() )
        {
            throw new GradleException( String.join( System.lineSeparator(), problems ) );
        }
    }
}
