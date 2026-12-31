package apps;

import java.util.ServiceConfigurationError;

import jmri.web.server.WebServer;

/**
 * Application for running JMRI server functions without a graphical interface.
 * Goal is to run on very light hardware, such as a Raspberry Pi, without
 * requiring the overhead associated with display functions. Needs an existing
 * JMRI profile ID passed to program, e.g. 
 *   <pre><code>JmriFaceless --profile=RPi.3d3f1dfc</code></pre>
 * NOTE: JMRI "server" functions based on ui components
 * (such as JmriJFrames) may need to be modified to check isHeadless() and
 * adjust their behavior as needed.
 * <p>
 * JmriFaceless always starts the web server, with the port and the other
 * settings of the profile. The web server gives the JSON API, with which a
 * client can use JMRI without a display. While
 * the web server runs, JMRI continues to run, also when the profile starts no
 * other server. If the web server cannot start, for example because its port
 * is in use, the web server logs the error and stops its threads, and
 * JmriFaceless stops when no other server runs.
 * <br>
 * <hr>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Steve Todd Copyright 2012
 */
public class JmriFaceless extends apps.AppsBase {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(JmriFaceless.class);
    public JmriFaceless(String[] args) {
        super("JmriFaceless", "JmriFacelessConfig3.xml", args);
    }

    /**
     * Accept the arguments <code>/enable_permissions</code> and
     * <code>/disable_permissions</code>. JmriFaceless is the only application
     * that accepts them.
     *
     * @param args the arguments passed to the application at launch
     */
    @Override
    protected void applyPermissionArguments(String[] args) {
        PermissionArguments.apply(args);
    }

    @Override
    public void start() {
        // WebServer.start() does nothing if a startup action of the profile
        // already started the web server
        try {
            WebServer.getDefault().start();
        } catch (RuntimeException | ServiceConfigurationError ex) {
            // ServiceLoader throws ServiceConfigurationError for a bad servlet provider
            log.error("Unable to start the web server", ex);
        }
        super.start();
    }

    // Main entry point
    public static void main(String args[]) {
        System.setProperty("java.awt.headless", "true");
        JmriFaceless app = new JmriFaceless(args);
        app.start();
    }

}
