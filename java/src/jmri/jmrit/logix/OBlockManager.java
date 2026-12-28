package jmri.jmrit.logix;

import javax.annotation.CheckForNull;
import javax.annotation.Nonnull;

import jmri.InstanceManagerAutoDefault;
import jmri.ProvidingManager;
import jmri.jmrit.display.layoutEditor.LayoutCrossings;
import jmri.managers.AbstractManager;

/**
 * Basic Implementation of an OBlockManager.
 * <p>
 * Note that this does not enforce any particular system naming convention.
 * <p>
 * Note this is a concrete class, there are now 2 types of Blocks (LayoutBlocks
 * use a Block member and inheritance). Perhaps now the proxyManager
 * strategy of interface/implementation pairs like other Managers should be
 * implemented.
 *
 * @author Bob Jacobsen Copyright (C) 2006
 * @author Pete Cressman Copyright (C) 2009
 */
public class OBlockManager extends AbstractManager<OBlock>
        implements ProvidingManager<OBlock>, InstanceManagerAutoDefault {

    public OBlockManager() {
        super(new jmri.jmrix.CaptiveSystemConnectionMemo("O", "OBlocks")); // NOI18N
        jmri.InstanceManager.getDefault(jmri.BlockHolders.class).addSource(holdingsSource);
        follow.start();
    }

    /** Keeps each OBlock's sensor and length in step with the Block it was imported from. */
    private final OBlocksFollowBlocks follow = new OBlocksFollowBlocks(this);

    /**
     * Says which warrant holds the track of a Block: each OBlock on the same
     * track that is allocated to a warrant. When another system lets go of
     * track, a warrant waiting at an OBlock on it looks again.
     */
    private final jmri.BlockHolders.Source holdingsSource = new jmri.BlockHolders.Source() {
        @Override
        public java.util.List<jmri.BlockHolders.Holding> getHoldings(jmri.Block track) {
            java.util.List<jmri.BlockHolders.Holding> list = new java.util.ArrayList<>();
            for (OBlock ob : getNamedBeanSet()) {
                Warrant w = ob.getWarrant();
                if (w != null && jmri.BlockHolders.isSameTrack(track, ob)) {
                    list.add(new jmri.BlockHolders.Holding(w, jmri.BlockHolders.Kind.WARRANT,
                            Bundle.getMessage("HeldByWarrant", w.getDisplayName(), w.getTrainName()),
                            r -> OBlock.isWarrantsTrain(r, w)));
                }
            }
            return list;
        }

        @Override
        public void released(jmri.Block track) {
            if (track instanceof OBlock) {
                return; // a warrant's own release: warrants watch their blocks
            }
            // a warrant may wait for track that crosses its own on the level
            java.util.Set<jmri.Block> tracks = new java.util.LinkedHashSet<>(LayoutCrossings.getBlocksCrossing(track));
            tracks.add(track);
            WarrantManager wm = jmri.InstanceManager.getNullableDefault(WarrantManager.class);
            for (OBlock ob : getNamedBeanSet()) {
                if (tracks.stream().anyMatch(t -> jmri.BlockHolders.isSameTrack(t, ob))) {
                    java.util.List<Warrant> warrants = new java.util.ArrayList<>();
                    if (wm != null) {
                        warrants.addAll(wm.getNamedBeanSet());
                    }
                    // and any waiting at it that isn't in the manager, as an NX Warrant isn't
                    for (java.beans.PropertyChangeListener l : ob.getPropertyChangeListeners()) {
                        if (l instanceof Warrant && warrants.stream().noneMatch(w -> w == l)) {
                            warrants.add((Warrant) l);
                        }
                    }
                    warrants.forEach(w -> w.trackReleasedElsewhere(ob));
                }
            }
        }
    };

    /** {@inheritDoc} Also starts keeping OBlocks in step with their Blocks, if not started yet. */
    @Override
    public void register(@Nonnull OBlock s) {
        super.register(s);
        follow.start();
    }

    @Override
    public void dispose() {
        jmri.InstanceManager.getDefault(jmri.BlockHolders.class).removeSource(holdingsSource);
        follow.stop();
        super.dispose();
    }

    @Override
    public int getXMLOrder() {
        return jmri.Manager.OBLOCKS;
    }

    @Override
    public char typeLetter() {
        return 'B';
    }

    /**
     * @param block an OBlock
     * @return the OBlocks whose track crosses its track on the level, as the
     *         Layout Editor panels have it; empty if there are none
     */
    @Nonnull
    java.util.List<OBlock> getBlocksCrossing(@Nonnull OBlock block) {
        java.util.List<OBlock> list = new java.util.ArrayList<>();
        java.util.Set<jmri.Block> tracks = jmri.jmrit.display.layoutEditor.LayoutCrossings.getBlocksCrossing(block);
        if (!tracks.isEmpty()) {
            for (OBlock ob : getNamedBeanSet()) {
                if (tracks.stream().anyMatch(t -> jmri.BlockHolders.isSameTrack(t, ob))) {
                    list.add(ob);
                }
            }
        }
        return list;
    }

    /**
     * A warrant has let go of an OBlock: warrants that wait for track that
     * crosses it look again.
     *
     * @param block the OBlock
     */
    void tellWarrantsAcross(@Nonnull OBlock block) {
        for (OBlock across : getBlocksCrossing(block)) {
            for (java.beans.PropertyChangeListener l : across.getPropertyChangeListeners()) {
                if (l instanceof Warrant) { // it watches the block it waits for
                    // later, as this may be on another warrant's thread
                    jmri.util.ThreadingUtil.runOnLayoutEventually(() -> ((Warrant) l).trackReleasedElsewhere(across));
                }
            }
        }
    }

    /**
     * Create a new OBlock if it does not exist.
     *
     * @param systemName System name
     * @param userName   User name
     * @return newly created OBlock, or null if an OBlock with the same
     * systemName or userName already exists, or if there
     * is trouble creating a new OBlock
     */
    @CheckForNull
    public OBlock createNewOBlock(@Nonnull String systemName, @CheckForNull String userName) {
        // Check that OBlock does not already exist
        OBlock r;
        if (userName != null && !userName.equals("")) {
            r = getByUserName(userName);
            if (r != null) {
                return null;
            }
        }
        if (!isValidSystemNameFormat(systemName)) {
            return null;
        }

        r = getBySystemName(systemName);
        if (r != null) {
            return null;
        }
        // OBlock does not exist, create a new OBlock
        r = new OBlock(systemName, userName);

        // Keep track of the last created auto system name
        updateAutoNumber(systemName);

        // save in the maps
        register(r);
        return r;
    }

    /**
     * Create a new OBlock using an automatically incrementing system
     * name.
     *
     * @param userName the user name for the new OBlock
     * @return null if an OBlock with the same systemName or userName already
     *         exists, or if there is trouble creating a new OBlock.
     */
    @CheckForNull
    public OBlock createNewOBlock(@Nonnull String userName) {
        return createNewOBlock(getAutoSystemName(), userName);
    }


    /**
     * Get an existing OBlock by a given name. First looks up assuming that name
     * is a User Name. If this fails looks up assuming that name is a System Name.
     * If both fail, returns null.
     *
     * @param name OBlock name
     * @return the OBlock, or null if not found.
     */
    @CheckForNull
    public OBlock getOBlock(@Nonnull String name) {
        OBlock r = getByUserName(name);
        if (r != null) {
            return r;
        }
        return getBySystemName(name);
    }

    @Override
    public OBlock provide(@Nonnull String name) {
        return provideOBlock(name);
    }

    @Nonnull
    public OBlock provideOBlock(@Nonnull String name) {
        if (name.trim().length() == 0) {
            throw new IllegalArgumentException("No name given for OBlock");
        }
        OBlock ob = getByUserName(name);
        if (ob == null) {
            ob = getBySystemName(name);
        }
        if (ob == null) {
            ob = createNewOBlock(name, null);
            if (ob == null) {
                throw new IllegalArgumentException("could not create OBlock \"" + name + "\"");
            }
        }
        return ob;
    }

    @Override
    @Nonnull
    public String getBeanTypeHandled(boolean plural) {
        return Bundle.getMessage(plural ? "BeanNameOBlocks" : "BeanNameOBlock");
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Class<OBlock> getNamedBeanClass() {
        return OBlock.class;
    }

}
