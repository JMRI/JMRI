package jmri.util.swing;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import javax.swing.UIManager;

import jmri.util.JUnitUtil;

import org.junit.jupiter.api.*;

/**
 *
 * @author Paul Bender Copyright (C) 2017
 */
public class ResizableImagePanelTest {

    @Test
    public void testCTor() {
        ResizableImagePanel t = new ResizableImagePanel();
        Assertions.assertNotNull( t, "exists");
    }

    @Test
    public void testEmptyPanelUsesLookAndFeelBackground() {
        ResizableImagePanel t = new ResizableImagePanel(null, 10, 10);
        BufferedImage painted = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = painted.createGraphics();
        t.paintComponent(graphics);
        graphics.dispose();
        Assertions.assertEquals( UIManager.getColor("Panel.background").getRGB(), painted.getRGB(5, 5));
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    // private static final Logger log = LoggerFactory.getLogger(ResizableImagePanelTest.class);

}
