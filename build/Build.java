import java.io.File;

import de.exware.nobuto.maven.MavenDependency;
import exware.AbstractExwareBuilder;

/**
 * Version 1
 * @author martin
 */
public class Build extends AbstractExwareBuilder
{
    public Build()
    {
        super("de.exware.systemtray");
    }
    
    @Override
    public void compile() throws Exception
    {
        addDependency(new MavenDependency("net.java.dev.jna", "jna", "5.19.1"));
        super.compile();
    }
    
    @Override
    public void localRepo() throws Exception
    {
        super.localRepo();
    }
    
    @Override
    public void dist() throws Exception
    {
        super.dist();
        new File("dist").mkdir();
        jar("dist/de.exware.systemtray-" + getVersion() + ".jar", "out", null);
    }
}
