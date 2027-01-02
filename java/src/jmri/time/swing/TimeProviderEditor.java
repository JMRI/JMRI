package jmri.time.swing;

import java.util.*;

import javax.annotation.Nonnull;
import javax.swing.JDialog;
import javax.swing.JPanel;

import jmri.jmrit.logixng.*;
import jmri.time.TimeProvider;

/**
 * View/Edit a TimeProvider.
 *
 * @author Daniel Bergqvist (C) 2026
 */
public interface TimeProviderEditor {

    /**
     * The configuration of this TimeProviderEditor.
     */
    interface Config {}

    /**
     * Set the dialog of this TPE.
     *
     * @param dialog the dialog
     */
    public void setJDialog(JDialog dialog);

    /**
     * Set the dialog of this TPE.
     *
     * @return the dialog
     */
    public JDialog getJDialog();

    /**
     * Get a configuration for a time provider.
     *
     * @param timeProvider the time provider for this configuration
     * @return a configuration for this time provider
     * @throws IllegalArgumentException if this class does not support the time provider
     */
    public JPanel getConfig(@Nonnull TimeProvider timeProvider)
            throws IllegalArgumentException;

    /**
     * Get a viewer/editor panel for a time provider.
     *
     * @param config the object for which to return a configuration panel
     * @param buttonPanel panel with the buttons
     * @return a panel that views/edits the time provider
     * @throws IllegalArgumentException when needed
     */
    public JPanel getEditorPanel(@Nonnull Config config, @Nonnull JPanel buttonPanel)
            throws IllegalArgumentException;

    /**
     * Validate the form.
     * <P>
     * The parameter errorMessage is used to give the error message in case of
     * an error. If there are errors, the error messages is added to the list
     * errorMessage.
     *
     * @param errorMessages the error messages in case of an error
     * @return true if data in the form is valid, false otherwise
     */
    public boolean validate(@Nonnull List<String> errorMessages);

    /**
     * Updates the object with the data in the form.
     *
     * @param object the object to update
     */
    public void updateObject(@Nonnull Base object);

    /**
     * Set default values for this dialog.
     * This method is used by tests to be able to run validation without
     * knowing which data that needs to be entered for the validation to pass.
     */
    public default void setDefaultValues() {
        // Do nothing
    }

    /**
     * Dispose the panel and remove all the listeners that this class may have
     * registered.
     */
    public void dispose();

}
