package apps.DecoderPro;

import apps.Apps;

import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JPanel;

import jmri.InstanceManager;
import jmri.jmrit.roster.swing.RosterFrameAction;
import jmri.jmrit.symbolicprog.tabbedframe.PaneOpsProgAction;
import jmri.jmrit.symbolicprog.tabbedframe.PaneProgAction;

/**
 * The JMRI application for configuring DCC decoders.
 * <p>
 * If an argument is provided at startup, it will be used as the name of the
 * configuration file. Note that this is just the name, not the path; the file
 * is searched for in the usual way, first in the preferences tree and then in
 * xml/
 *
 * <hr>
 * This file is part of JMRI.
 * <p>
 * JMRI is free software; you can redistribute it and/or modify it under the
 * terms of version 2 of the GNU General Public License as published by the Free
 * Software Foundation. See the "COPYING" file for a copy of this license.
 * <p>
 * JMRI is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR
 * A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * @author Bob Jacobsen Copyright 2003, 2004, 2007
 */
public class DecoderPro extends Apps {

    DecoderPro() {
        super();
    }

    @Override
    protected String logo() {
        return "resources/decoderpro.gif";
    }

    @Override
    protected String mainWindowHelpID() {
        return "package.apps.DecoderPro.DecoderPro";
    }

    @Override
    protected String line1() {
        return Bundle.getMessage("DecoderProVersionCredit", jmri.Version.name());
    }

    @Override
    protected String line2() {
        return "https://jmri.org/DecoderPro";
    }

    /**
     * JPanel displayed as DecoderPro v2 main screen.
     */
    @Override
    protected JPanel statusPanel() {
        JPanel j = new JPanel();
        j.setLayout(new BoxLayout(j, BoxLayout.Y_AXIS));
        j.add(super.statusPanel());

        // Buttons
        Action serviceprog = new PaneProgAction(Bundle.getMessage("DpButtonUseProgrammingTrack"));
        Action opsprog = new PaneOpsProgAction(Bundle.getMessage("DpButtonProgramOnMainTrack"));
        Action quit = new AbstractAction(Bundle.getMessage("MenuItemQuit")) {
            @Override
            public void actionPerformed(ActionEvent e) {
                Apps.handleQuit();
            }
        };

        JButton roster = new JButton(new RosterFrameAction());
        roster.setAlignmentX(Component.CENTER_ALIGNMENT);
        j.add(roster);
        JButton b1 = new JButton(Bundle.getMessage("DpButtonUseProgrammingTrack"));
        b1.addActionListener(serviceprog);
        b1.setAlignmentX(Component.CENTER_ALIGNMENT);
        j.add(b1);
        if (InstanceManager.getNullableDefault(jmri.GlobalProgrammerManager.class) == null
                || !InstanceManager.getDefault(jmri.GlobalProgrammerManager.class).isGlobalProgrammerAvailable()) {
            b1.setEnabled(false);
            b1.setToolTipText(Bundle.getMessage("MsgServiceButtonDisabled"));
        }
        JButton m1 = new JButton(Bundle.getMessage("DpButtonProgramOnMainTrack"));
        m1.addActionListener(opsprog);
        m1.setAlignmentX(Component.CENTER_ALIGNMENT);
        j.add(m1);
        if (InstanceManager.getNullableDefault(jmri.AddressedProgrammerManager.class) == null
                || !InstanceManager.getDefault(jmri.AddressedProgrammerManager.class).isAddressedModePossible()) {
            m1.setEnabled(false);
            m1.setToolTipText(Bundle.getMessage("MsgOpsButtonDisabled"));
        }

        JPanel p3 = new JPanel();
        p3.setLayout(new FlowLayout());
        h1 = new JButton(Bundle.getMessage("ButtonHelp"));
        // as globalHelpBroker is still null, wait to attach help target after help menu is created
        h1.setAlignmentX(Component.CENTER_ALIGNMENT);
        p3.add(h1);
        JButton q1 = new JButton(Bundle.getMessage("ButtonQuit"));
        q1.addActionListener(quit);
        q1.setAlignmentX(Component.CENTER_ALIGNMENT);
        p3.add(q1);
        j.add(p3);

        return j;
    }

    /**
     * Help button on Main Screen.
     */
    private JButton h1;

    /**
     * {@inheritDoc}
     */
    @Override
    protected void attachHelp() {
        if (h1 != null) {
            jmri.util.HelpUtil.addHelpToComponent(h1, "html.apps.DecoderPro.index");
        }
    }

// main() method was commented out since it's probably not used anymore
// See: https://jmri-developers.groups.io/g/jmri/message/12240  (2026-02-16)
// But it turns out that it is:
// See: https://groups.io/g/jmriusers/message/257059  (2026-12-11)

    // Main entry point
    public static void main(String args[]) {

        // Set up system properties that needs to be loaded early
        jmri.util.EarlyInitializationPreferences.getInstance().loadAndSetPreferences();

        // show splash screen early
        splash(true);

        Apps.setStartupInfo("DecoderPro");

        setConfigFilename("DecoderProConfig2.properties", args);
        DecoderPro dp = new DecoderPro();
        jmri.util.JmriJFrame f = new jmri.util.JmriJFrame(jmri.Application.getApplicationName());
        createFrame(dp, f);

        log.debug("main initialization done");
        splash(false);
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(DecoderPro.class);
}
