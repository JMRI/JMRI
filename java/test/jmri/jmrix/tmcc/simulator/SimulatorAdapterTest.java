package jmri.jmrix.tmcc.simulator;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;

import org.junit.jupiter.api.*;

/**
 * Tests for simulated SimulatorAdapter class.
 *
 * @author Paul Bender Copyright (C) 2016
 **/
public class SimulatorAdapterTest {

    private SimulatorAdapter adapter;
    private final List<String> heard = new CopyOnWriteArrayList<>();

   @Test
   public void testTmccSimulatorAdapterConstructor(){
      Assertions.assertNotNull( new SimulatorAdapter(), "SimulatorAdapter constructor");
   }

    private SimulatorAdapter started() {
        adapter = new SimulatorAdapter();
        adapter.openPort("(None Selected)", "JMRI test");
        ThreadingUtil.runOnLayout(adapter::configure);
        adapter.addMessageListener((message, timeNanos) -> heard.add(message));
        return adapter;
    }

    private void send(int... bytes) throws IOException {
        DataOutputStream out = adapter.getOutputStream();
        byte[] b = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            b[i] = (byte) bytes[i];
        }
        out.write(b);
        out.flush();
    }

    @Test
    public void testPartOfACommandIsPassedOnAsRead() throws IOException {
        started();
        // each part is read before the next is sent, so the simulator reads them apart
        send(0xFE);
        JUnitUtil.waitFor(() -> heard.size() == 1, "first part read");
        send(0x01, 0xE3);
        JUnitUtil.waitFor(() -> heard.size() == 2, "second part read");
        Assertions.assertEquals(List.of("FE", "01 E3"), heard, "the bytes as read, and no others");
    }

    @Test
    public void testTwoCommandsReadTogetherArePassedOn() throws IOException {
        started();
        send(0xFE, 0x01, 0xE3, 0xFE, 0x01, 0xE0);
        JUnitUtil.waitFor(() -> String.join(" ", heard).length() >= 17, "both commands read");
        Assertions.assertEquals("FE 01 E3 FE 01 E0", String.join(" ", heard));
    }

   @BeforeEach
   public void setUp() {
        JUnitUtil.setUp();

        JUnitUtil.initDefaultUserMessagePreferences();
   }

   @AfterEach
   public void tearDown(){
        if (adapter != null) {
            adapter.getSystemConnectionMemo().getTrafficController().terminateThreads();
            ThreadingUtil.runOnLayout(adapter::dispose);
            adapter = null;
        }
        JUnitUtil.tearDown();
   }

}
