package jmri.jmrit.display;

import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;

import jmri.InstanceManager;
import jmri.time.TimeProviderManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JemmyUtil;

import org.junit.jupiter.api.*;
import org.junit.Assert;

import org.junit.jupiter.api.condition.DisabledIfSystemProperty;

/**
 * Test simple functioning of AnalogClock2Display
 *
 * @author Paul Bender Copyright (C) 2016
 */
@DisabledIfSystemProperty(named = "java.awt.headless", matches = "true")
public class AnalogClock2DisplayTest extends PositionableJComponentTest {

    private AnalogClock2Display a = null;

    @Test
    public void testUrlCtor(){

        AnalogClock2Display a1 = new AnalogClock2Display(editor,"foo");
        Assert.assertNotNull("AnalogClock2Display url Constructor",a1);
        a1.dispose();
    }

    @Test
    public void testGetFaceWidth(){

        Assert.assertEquals("Face Width",166,a.getFaceWidth());
    }

    @Test
    public void testGetFaceWeight(){

        Assert.assertEquals("Face Height",166,a.getFaceHeight());
    }

    @Test
    public void testGetAndSetURL(){

        Assert.assertNull("URL before set",a.getURL());
        a.setULRL("bar");
        Assert.assertEquals("URL after set","bar",a.getURL());
    }

    // the computer clock can't change its rate or stop
    private void useComputerClock() {
        InstanceManager.getDefault(TimeProviderManager.class).getMainTimeProviderHandler().setUsePrimaryTimeProvider(false);
    }

    private void clickAndCloseErrorDialog(JMenuItem item) {
        Thread dialog = JemmyUtil.createModalDialogOperatorThread(Bundle.getMessage("ErrorTitle"), Bundle.getMessage("ButtonOK"));
        ThreadingUtil.runOnGUI(item::doClick);
        JUnitUtil.waitThreadTerminated(dialog);
    }

    @Test
    public void testRunRefused(){

        useComputerClock();
        a.setScaleMenu(new JPopupMenu());
        clickAndCloseErrorDialog(a.runMenu);
        JUnitAppender.assertWarnMessage("Unable to start or stop the clock: IUSystemClock can't start or stop");
    }

    @Test
    public void testRateRefused(){

        useComputerClock();
        JPopupMenu popup = new JPopupMenu();
        a.setScaleMenu(popup);
        JMenu rateMenu = (JMenu) popup.getComponent(1);
        clickAndCloseErrorDialog(rateMenu.getItem(1));
        JUnitAppender.assertErrorMessageStartsWith("TimebaseRateException for rate= 2");
        Assert.assertEquals("rate unchanged", 1.0, a.rate, 0.0);
    }

    @Override
    @BeforeEach
    public void setUp() {
        super.setUp();
        editor = new EditorScaffold();
        p = a = new AnalogClock2Display(editor);
    }

    @AfterEach
    @Override
    public void tearDown() {
        if (a != null) {
            a.dispose();
        }
        super.tearDown();
    }

}
