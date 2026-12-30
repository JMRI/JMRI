package jmri.util.swing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Insets;

import javax.swing.*;

import jmri.util.JUnitUtil;
import jmri.util.ThreadingUtil;
import jmri.util.junit.annotations.DisabledIfHeadless;

import org.junit.jupiter.api.*;

/**
 * Tests for the WindowUtil class.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
@DisabledIfHeadless
public class WindowUtilTest {

    private JFrame frame;

    @Test
    public void testKeepRowsWhole() {
        JPanel narrow = new JPanel();
        JPanel wide = new JPanel();
        JButton button = new JButton("A Button With a Long Name");
        int needed = ThreadingUtil.runOnGUIwithReturn(() -> {
            narrow.add(new JButton("A"));
            wide.add(button);
            wide.add(new JButton("Another"));
            JPanel main = new JPanel(new BorderLayout());
            main.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 9));
            main.add(narrow, BorderLayout.NORTH);
            main.add(wide, BorderLayout.SOUTH);
            frame = new JFrame("WindowUtilTest");
            frame.add(main);
            WindowUtil.keepRowsWhole(frame, narrow, wide);
            Insets in = frame.getInsets();
            return wide.getPreferredSize().width + 12 + 9 + in.left + in.right;
        });
        int first = minimumWidth();
        assertEquals(needed, first, "the wider row, and the borders round it");

        setText(button, "A Button With an Even Longer Name", wide);
        int second = minimumWidth();
        assertTrue(second > first, "wider with the row");
        assertTrue(ThreadingUtil.runOnGUIwithReturn(() -> frame.getWidth()) >= second, "and the window with it");

        setText(button, "B", wide);
        assertEquals(second, minimumWidth(), "never narrower");
    }

    private void setText(JButton button, String text, JPanel row) {
        ThreadingUtil.runOnGUI(() -> {
            button.setText(text);
            WindowUtil.keepRowsWhole(frame, row);
        });
    }

    private int minimumWidth() {
        return ThreadingUtil.runOnGUIwithReturn(() -> frame.getMinimumSize().width);
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        if (frame != null) {
            JUnitUtil.dispose(frame);
        }
        JUnitUtil.tearDown();
    }
}
