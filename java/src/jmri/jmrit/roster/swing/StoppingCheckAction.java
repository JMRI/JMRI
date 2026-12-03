package jmri.jmrit.roster.swing;

import java.awt.BorderLayout;
import java.awt.event.ActionEvent;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import jmri.jmrit.roster.DecoderStoppingCheck;
import jmri.jmrit.roster.RosterEntry;
import jmri.util.JmriJFrame;
import jmri.util.swing.JmriAbstractAction;
import jmri.util.swing.JmriPanel;

/**
 * Show what a roster entry's decoder settings mean for starting and stopping
 * it automatically. It only reads the roster entry.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.2
 */
public class StoppingCheckAction extends JmriAbstractAction {

    public StoppingCheckAction(String s) {
        super(s);
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        JmriJFrame frame = new JmriJFrame(Bundle.getMessage("StoppingCheckTitle"));
        RosterEntryComboBox box = new RosterEntryComboBox();
        JTextArea text = new JTextArea(12, 60);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        box.addActionListener(ev -> text.setText(report(box.getSelectedRosterEntries())));

        JPanel top = new JPanel(new BorderLayout());
        top.add(box, BorderLayout.NORTH);
        top.add(new JLabel(Bundle.getMessage("StoppingCheckIntro")), BorderLayout.SOUTH);
        JPanel panel = new JPanel(new BorderLayout(5, 5));
        panel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));
        panel.add(top, BorderLayout.NORTH);
        panel.add(new JScrollPane(text), BorderLayout.CENTER);
        frame.getContentPane().add(panel);
        frame.addHelpMenu("package.jmri.jmrit.roster.swing.speedprofile.SpeedProfileFrame", true);
        text.setText(report(box.getSelectedRosterEntries()));
        frame.pack();
        frame.setVisible(true);
    }

    static String report(RosterEntry[] entries) {
        if (entries == null || entries.length == 0) {
            return "";
        }
        return String.join("\n", DecoderStoppingCheck.check(entries[0]));
    }

    @Override
    public JmriPanel makePanel() {
        return null; // not used by this class's actionPerformed
    }
}
