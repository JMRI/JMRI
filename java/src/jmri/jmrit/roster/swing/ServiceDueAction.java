package jmri.jmrit.roster.swing;

import java.awt.event.ActionEvent;

import javax.swing.AbstractAction;

/**
 * Opens the window showing how long each loco has run and when it is due
 * for service.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class ServiceDueAction extends AbstractAction {

    public ServiceDueAction(String name) {
        super(name);
    }

    public ServiceDueAction() {
        this(Bundle.getMessage("MenuServiceDue"));
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        ServiceDueFrame f = new ServiceDueFrame();
        f.setVisible(true);
    }

}
