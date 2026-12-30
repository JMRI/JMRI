package jmri.util.swing;

import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Window;

import javax.annotation.Nonnull;

import jmri.InvokeOnGuiThread;

/**
 * Common utility methods for working with windows.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
public class WindowUtil {

    // class only supplies static methods
    private WindowUtil() {
    }

    /**
     * Keep a window at least as wide as the widest of some rows in it, such as
     * its rows of buttons, so nothing in them is hidden or cut off when the
     * window is made narrower.
     * <p>
     * Call it again if a row gets wider; the minimum width never gets smaller.
     * A window not yet packed is packed first, as the width of its borders is
     * not known until then.
     *
     * @param window the window, with the rows already in it
     * @param rows   the rows to keep whole
     */
    @InvokeOnGuiThread
    public static void keepRowsWhole(@Nonnull Window window, @Nonnull Container... rows) {
        if (!window.isDisplayable()) {
            window.pack();
        }
        int width = window.isMinimumSizeSet() ? window.getMinimumSize().width : 0;
        for (Container row : rows) {
            int needed = row.getPreferredSize().width;
            Container c = row;
            do {
                c = c.getParent();
                Insets in = c.getInsets();
                needed += in.left + in.right;
            } while (c != window);
            width = Math.max(width, needed);
        }
        window.setMinimumSize(new Dimension(width, window.getMinimumSize().height));
    }

}
