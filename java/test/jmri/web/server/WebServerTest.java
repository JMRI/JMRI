package jmri.web.server;

import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;

import org.eclipse.jetty.util.component.AbstractLifeCycle;
import org.eclipse.jetty.util.component.LifeCycle;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the jmri.web.server.WebServer class
 *
 * @author Paul Bender Copyright (C) 2012,2016
 */
public class WebServerTest {

    @Test
    public void testGetPort() {
        WebServer a = WebServer.getDefault();
        assertEquals( 12080, a.getPort(), "Default Port");
    }

    @Test
    public void testPreferencesToURI() {
        assertEquals( "/prefs/", WebServer.portablePathToURI("preference:"), "URI for Preferences directory");
    }

    @Test
    public void testProgramToURI() {
        assertEquals( "/dist/", WebServer.portablePathToURI("program:"), "URI for Program directory");
    }

    @Test
    public void testProfileToURI() {
        assertEquals( "/project/", WebServer.portablePathToURI("profile:"), "URI for Profile directory");
    }

    @Test
    public void testSettingsToURI() {
        assertEquals( "/settings/", WebServer.portablePathToURI("settings:"), "URI for Settings directory");
    }

    @Test
    public void testOtherToURI() {
        assertNull( WebServer.portablePathToURI("roster:"), "URI for Other directory");
    }

    @Test
    public void testStartAndStop() throws Exception {
        WebServer a = new WebServer();
        a.start();
        JUnitUtil.waitFor(() -> a.isStarted(), "server failed to start in time");
        assertTrue(a.isStarted());
        a.stop();
        JUnitUtil.waitFor(() -> a.isStopped(), "server failed to stop in time");
        assertTrue(a.isStopped());
    }

    @Test
    public void testStartFromTwoThreads() throws Exception {
        WebServerPreferences preferences = new WebServerPreferences();
        try (ServerSocket socket = new ServerSocket(0)) {
            preferences.setPort(socket.getLocalPort());
        }
        WebServer a = new WebServer(preferences);
        CountDownLatch go = new CountDownLatch(1);
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        Runnable starter = () -> {
            try {
                go.await();
                a.start();
            } catch (InterruptedException | RuntimeException ex) {
                errors.add(ex);
            }
        };
        Thread first = new Thread(starter, "first start");
        Thread second = new Thread(starter, "second start");
        try {
            first.start();
            second.start();
            go.countDown();
            first.join(10000);
            second.join(10000);
            assertFalse(first.isAlive(), "first start ended");
            assertFalse(second.isAlive(), "second start ended");
            JUnitUtil.waitFor(() -> a.isStarted(), "server failed to start in time");
            // a third call while the server runs does nothing
            a.start();
            assertTrue(errors.isEmpty(), "no error: " + errors);
            assertTrue(a.isStarted());
        } finally {
            a.stop();
            JUnitUtil.waitFor(() -> a.isStopped(), "server failed to stop in time");
        }
    }

    @Test
    public void testStartWithPortInUse() throws Exception {
        try (ServerSocket busy = new ServerSocket(0)) {
            WebServerPreferences preferences = new WebServerPreferences();
            preferences.setPort(busy.getLocalPort());
            WebServer a = new WebServer(preferences);
            // a Jetty server is stopped before it starts, thus wait for the events
            CountDownLatch failed = new CountDownLatch(1);
            CountDownLatch stopped = new CountDownLatch(1);
            a.addLifeCycleListener(new AbstractLifeCycle.AbstractLifeCycleListener() {
                @Override
                public void lifeCycleFailure(LifeCycle lc, Throwable cause) {
                    failed.countDown();
                }

                @Override
                public void lifeCycleStopped(LifeCycle lc) {
                    stopped.countDown();
                }
            });
            a.start();
            assertTrue(failed.await(10, TimeUnit.SECONDS), "start failed");
            // the failed server stops, so that its threads do not keep JMRI running
            assertTrue(stopped.await(10, TimeUnit.SECONDS), "failed server stopped");
            assertTrue(a.isStopped());
            JUnitAppender.suppressErrorMessage("Web Server failed");
            JUnitAppender.suppressErrorMessage("Exception starting Web Server");
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        JUnitUtil.initZeroConfServiceManager();
    }

    @AfterEach
    public void tearDown() {
        assertTrue(JUnitUtil.resetZeroConfServiceManager());
        JUnitUtil.tearDown();
    }
}
