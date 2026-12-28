package jmri.jmrit.roster.swing.speedprofile;

import javax.annotation.Nonnull;

/**
 * Runs a loco at a throttle setting and says how fast it went. One run at a
 * time, on the layout thread (Swing thread).
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
interface SpeedRuns {

    /**
     * Told how a run went.
     */
    interface Listener {

        /**
         * The run is over and the loco stands ready for the next.
         *
         * @param speed       how fast it went, mm/s; 0 if it didn't get there
         *                    in the time allowed
         * @param uncertainty how far out that may be, mm/s
         */
        void measured(double speed, double uncertainty);

        /**
         * No more runs can be made.
         *
         * @param reason why
         */
        void failed(@Nonnull String reason);
    }

    /**
     * Make a run.
     *
     * @param setting        the throttle setting, more than 0
     * @param forward        true to run forward
     * @param timeoutSeconds how long it may take to reach each sensor
     * @param listener       told how it went, later
     */
    void run(float setting, boolean forward, double timeoutSeconds, @Nonnull Listener listener);

    /**
     * Stop the loco and forget the run being made, if there is one: its
     * listener isn't told.
     */
    void cancel();
}
