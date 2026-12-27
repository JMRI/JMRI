package jmri.jmrit.trainrecord.swing;

import java.awt.Component;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.List;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;

import jmri.Block;
import jmri.InstanceManager;
import jmri.TrainRecord;
import jmri.TrainRecord.End;
import jmri.TrainRecordManager;
import jmri.jmrit.trainrecord.TrainCorrections;
import jmri.util.IntlUtilities;
import jmri.util.ThreadingUtil;
import jmri.util.swing.JmriJOptionPane;

/**
 * Asks what was uncoupled from a train, or coupled to it, for the buttons in
 * the Train Positions window and the Block dialog, and tells train tracking
 * (see {@link TrainCorrections#uncoupled} and {@link TrainCorrections#joined}).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
final class UncoupleAndJoin {

    private UncoupleAndJoin() {
    }

    /**
     * @param train a train's record, or null
     * @return true if stock can be uncoupled from it, or coupled to it: it is
     *         on the layout, and isn't itself stock left standing
     */
    static boolean isTrain(@CheckForNull TrainRecord train) {
        return train != null && !train.isDisposed() && train.isPlaced() && train.getLeftStandingBy() == null;
    }

    /**
     * Ask what was uncoupled from a train and left standing, and record it.
     *
     * @param parent the window it is asked from
     * @param train  the train's record; nothing is asked if it isn't on the
     *               layout, or is itself stock left standing
     */
    static void askUncoupled(@CheckForNull Component parent, @CheckForNull TrainRecord train) {
        if (train == null || !isTrain(train)) {
            return;
        }
        JTextField name = new JTextField(unusedName(train), 25);
        JRadioButton rear = new JRadioButton(endText(train, End.REAR), true);
        JRadioButton front = new JRadioButton(endText(train, End.FRONT));
        group(rear, front);
        JRadioButton all = new JRadioButton(Bundle.getMessage("UncoupleAll"), true);
        JRadioButton some = new JRadioButton(Bundle.getMessage("UncoupleSome"));
        group(all, some);
        JTextField length = new JTextField(8);
        length.setToolTipText(Bundle.getMessage("UncoupleLengthHint"));
        length.setEnabled(false);
        some.addItemListener(e -> length.setEnabled(some.isSelected()));

        JPanel panel = column(
                new JLabel(Bundle.getMessage("UncoupleWhichEnd", train.getName())), rear, front,
                Box.createVerticalStrut(8),
                new JLabel(Bundle.getMessage("UncoupleHowMuch")), all, some,
                labelled("UncoupleLength", length),
                new JLabel(Bundle.getMessage("UncoupleWarning")),
                Box.createVerticalStrut(8),
                labelled("UncoupleName", name));
        if (!ask(parent, panel, "UncoupleTitle", "UncoupleOk") || !isTrain(train)) {
            return;
        }
        String stock = name.getText().trim();
        if (stock.isEmpty() || manager().getByName(stock) != null) {
            refuse(parent, Bundle.getMessage("UncoupleBadName", stock), "UncoupleTitle");
            return;
        }
        Double left = null;
        if (some.isSelected()) {
            left = train.getHoldingLength(); // as much as it can be, unless it is given
            if (!length.getText().trim().isEmpty()) {
                left = lengthIn(length);
                if (left == null) {
                    refuse(parent, Bundle.getMessage("UncoupleBadLength", length.getText().trim()), "UncoupleTitle");
                    return;
                }
            }
        }
        Double lengthMm = left;
        End end = rear.isSelected() ? End.REAR : End.FRONT;
        boolean[] done = new boolean[1];
        ThreadingUtil.runOnLayout(() -> {
            try {
                TrainCorrections.uncoupled(train, stock, end, lengthMm);
                done[0] = true;
            } catch (IllegalArgumentException ex) {
                log.debug("Not uncoupled", ex);
            }
        });
        if (!done[0]) {
            // the rest has been checked above
            refuse(parent, Bundle.getMessage("UncoupleNotSeen", train.getName()), "UncoupleTitle");
        }
    }

    /**
     * Ask which stock left standing a train was coupled to, and record it.
     *
     * @param parent the window it is asked from
     * @param train  the train's record; nothing is asked if it isn't on the
     *               layout, or is itself stock left standing
     */
    static void askJoined(@CheckForNull Component parent, @CheckForNull TrainRecord train) {
        if (train == null || !isTrain(train)) {
            return;
        }
        List<TrainRecord> standing = standingStock(train);
        if (standing.isEmpty()) {
            JmriJOptionPane.showMessageDialog(parent, Bundle.getMessage("JoinNone"), Bundle.getMessage("JoinTitle"),
                    JmriJOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JComboBox<String> stock = new JComboBox<>();
        for (TrainRecord r : standing) {
            stock.addItem(Bundle.getMessage("JoinChoice", r.getName(), blockNames(r)));
        }
        List<Block> blocks = train.getBlocks();
        boolean atFront = !isBeside(standing.get(0), blocks.get(blocks.size() - 1))
                && isBeside(standing.get(0), blocks.get(0));
        JRadioButton rear = new JRadioButton(endText(train, End.REAR), !atFront);
        JRadioButton front = new JRadioButton(endText(train, End.FRONT), atFront);
        group(rear, front);
        JPanel panel = column(labelled("JoinStock", stock), Box.createVerticalStrut(8),
                new JLabel(Bundle.getMessage("JoinWhichEnd", train.getName())), rear, front);
        if (!ask(parent, panel, "JoinTitle", "JoinOk")) {
            return;
        }
        TrainRecord chosen = standing.get(stock.getSelectedIndex());
        End end = rear.isSelected() ? End.REAR : End.FRONT;
        ThreadingUtil.runOnLayout(() -> {
            if (isTrain(train) && !chosen.isDisposed() && chosen.isPlaced() && chosen.getLeftStandingBy() != null) {
                TrainCorrections.joined(train, chosen, end);
            }
        });
    }

    /**
     * @param train a train on the layout
     * @return the stock left standing, that in or next to the train's Blocks
     *         first
     */
    @Nonnull
    private static List<TrainRecord> standingStock(@Nonnull TrainRecord train) {
        List<TrainRecord> near = new ArrayList<>();
        List<TrainRecord> others = new ArrayList<>();
        for (TrainRecord r : manager().getRecords()) {
            if (r != train && r.isPlaced() && r.getLeftStandingBy() != null) {
                (train.getBlocks().stream().anyMatch(b -> isBeside(r, b)) ? near : others).add(r);
            }
        }
        near.addAll(others);
        return near;
    }

    private static boolean isBeside(@Nonnull TrainRecord r, @Nonnull Block block) {
        return r.getBlocks().contains(block) || TrainCorrections.isNextTo(r, block);
    }

    @Nonnull
    private static String unusedName(@Nonnull TrainRecord train) {
        String name = Bundle.getMessage("UncoupleNameOffered", train.getName());
        String offered = name;
        for (int i = 2; manager().getByName(offered) != null; i++) {
            offered = name + " " + i;
        }
        return offered;
    }

    @Nonnull
    private static String endText(@Nonnull TrainRecord train, @Nonnull End end) {
        List<Block> blocks = train.getBlocks();
        Block at = blocks.get(end == End.FRONT ? 0 : blocks.size() - 1);
        return Bundle.getMessage(end == End.FRONT ? "UncoupleFront" : "UncoupleRear", at.getDisplayName());
    }

    @Nonnull
    private static String blockNames(@Nonnull TrainRecord r) {
        List<String> names = new ArrayList<>();
        r.getBlocks().forEach(b -> names.add(b.getDisplayName()));
        return String.join(", ", names);
    }

    @CheckForNull
    private static Double lengthIn(@Nonnull JTextField field) {
        try {
            double mm = IntlUtilities.doubleValue(field.getText().trim());
            return mm > 0 ? mm : null;
        } catch (ParseException ex) {
            return null;
        }
    }

    private static void group(JRadioButton... buttons) {
        ButtonGroup group = new ButtonGroup();
        for (JRadioButton b : buttons) {
            group.add(b);
        }
    }

    @Nonnull
    private static JPanel labelled(@Nonnull String key, @Nonnull JComponent field) {
        JPanel row = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEADING, 5, 2));
        JLabel label = new JLabel(Bundle.getMessage(key));
        label.setLabelFor(field);
        row.add(label);
        row.add(field);
        return row;
    }

    @Nonnull
    private static JPanel column(Component... parts) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (Component c : parts) {
            if (c instanceof JComponent) {
                ((JComponent) c).setAlignmentX(Component.LEFT_ALIGNMENT);
            }
            panel.add(c);
        }
        return panel;
    }

    private static boolean ask(@CheckForNull Component parent, @Nonnull JPanel panel, @Nonnull String titleKey,
            @Nonnull String okKey) {
        Object[] options = {Bundle.getMessage(okKey), Bundle.getMessage("ButtonCancel")};
        return JmriJOptionPane.showOptionDialog(parent, panel, Bundle.getMessage(titleKey),
                JmriJOptionPane.DEFAULT_OPTION, JmriJOptionPane.PLAIN_MESSAGE, null, options, options[0]) == 0;
    }

    private static void refuse(@CheckForNull Component parent, @Nonnull String text, @Nonnull String titleKey) {
        JmriJOptionPane.showMessageDialog(parent, text, Bundle.getMessage(titleKey), JmriJOptionPane.WARNING_MESSAGE);
    }

    /**
     * Make one of the two buttons.
     *
     * @param key     the message key of its text; its tool tip's has "Hint"
     *                after it
     * @param pressed what it does
     * @return the button
     */
    @Nonnull
    static JButton button(@Nonnull String key, @Nonnull Runnable pressed) {
        JButton b = new JButton(Bundle.getMessage(key));
        b.setToolTipText(Bundle.getMessage(key + "Hint"));
        b.addActionListener(e -> pressed.run());
        return b;
    }

    @Nonnull
    private static TrainRecordManager manager() {
        return InstanceManager.getDefault(TrainRecordManager.class);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(UncoupleAndJoin.class);
}
