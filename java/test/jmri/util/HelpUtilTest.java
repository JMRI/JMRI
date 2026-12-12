package jmri.util;

import java.awt.Desktop;
import java.io.File;

import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import javax.swing.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class HelpUtilTest {

    @Test
    @DisabledIfHeadless
    public void testCTor() {

        JMenuBar menuBar = new JMenuBar();
        int initialMenuCount = menuBar.getMenuCount();
        HelpUtil.helpMenu(menuBar,"test",true);
        menuBar.getMenu(0);
        assertThat(menuBar.getMenuCount()).withFailMessage("Help Menu not created")
                .isGreaterThan(initialMenuCount);
    }

    @Test
    public void testTestsOpenNoBrowser() {
        // a test that opens a help page, as the JInput tool does when it finds no controllers
        assertEquals("true", System.getProperty(HelpUtil.NO_BROWSER_PROPERTY), "set for every test");
        try (MockedStatic<Desktop> desktop = Mockito.mockStatic(Desktop.class)) {
            assertDoesNotThrow(() -> HelpUtil.openWebPage("file:///no/such/help.html"), "a page");
            assertDoesNotThrow(() -> HelpUtil.openWindowsFile(new File("no-such-help.html")), "a Windows file");
            desktop.verifyNoInteractions();
        }
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(HelpUtilTest.class);

}
