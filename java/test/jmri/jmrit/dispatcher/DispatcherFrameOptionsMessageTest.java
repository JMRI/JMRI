package jmri.jmrit.dispatcher;

import java.util.concurrent.atomic.AtomicReference;

import jmri.InstanceManager;
import jmri.util.JUnitAppender;
import jmri.util.JUnitUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;
import org.netbeans.jemmy.operators.JButtonOperator;
import org.netbeans.jemmy.operators.JDialogOperator;

/**
 * The Dispatcher is made while the InstanceManager holds its lock for the
 * Dispatcher, so it must not wait for the user while it is made.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class DispatcherFrameOptionsMessageTest {

    @Test
    public void testAutoAllocateMessageAfterTheDispatcherIsMade() throws InterruptedException {
        // options asking for Auto Allocate, with no Layout Editor panel open
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/TestTrainDispatcherOptions.xml");
        AtomicReference<DispatcherFrame> made = new AtomicReference<>();
        Thread maker = new Thread(() -> made.set(InstanceManager.getDefault(DispatcherFrame.class)), "make Dispatcher");
        maker.start();
        maker.join(10000);
        boolean madeWithoutWaiting = !maker.isAlive();

        // the message is shown, then or later: close it
        JDialogOperator message = new JDialogOperator(Bundle.getMessage("MessageTitle"));
        new JButtonOperator(message, Bundle.getMessage("ButtonOK")).push();
        maker.join(10000);

        Assertions.assertTrue(madeWithoutWaiting, "Dispatcher made without waiting for the message to be closed");
        Assertions.assertNotNull(made.get());
        Assertions.assertFalse(made.get().getAutoAllocate(), "Auto Allocate turned off");
        JUnitAppender.assertWarnMessage("Auto Allocate requires a Layout Editor panel; it is turned off");
        JUnitUtil.dispose(made.get());
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        // back to the options the other Dispatcher tests use, without Auto Allocate
        OptionsFile.setDefaultFileName("java/test/jmri/jmrit/dispatcher/dispatcheroptions.xml");
        JUnitUtil.clearShutDownManager();
        JUnitUtil.tearDown();
    }

}
