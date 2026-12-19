package jmri.jmrit.display.layoutEditor.configurexml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import jmri.Block;
import jmri.BlockManager;
import jmri.ConfigureManager;
import jmri.InstanceManager;
import jmri.JmriException;
import jmri.jmrit.display.layoutEditor.LayoutBlock;
import jmri.jmrit.display.layoutEditor.LayoutBlockManager;
import jmri.util.JUnitUtil;

import org.junit.Assert;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

/**
 * LayoutBlockManagerXmlTest.java
 *
 * Test for the LayoutBlockManagerXml class
 *
 * @author   Paul Bender  Copyright (C) 2016
 */
public class LayoutBlockManagerXmlTest {

    @Test
    public void testCtor(){
      Assert.assertNotNull("LayoutBlockManagerXml constructor",new LayoutBlockManagerXml());
    }

    @Test
    public void testLoadLinksExistingBlocks(@TempDir Path tempDir) throws IOException, JmriException {
        JUnitUtil.initConfigureManager();
        Path file = tempDir.resolve("layout.xml");
        // Put layout blocks first so linking depends on adapter load order.
        Files.writeString(file, "<layout-config xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance'"
                + " xsi:noNamespaceSchemaLocation='http://jmri.org/xml/schema/layout-5-5-5.xsd'>"
                + "<layoutblocks class='jmri.jmrit.display.layoutEditor.configurexml.LayoutBlockManagerXml'>"
                + layoutBlockXml("ILB1", "BlockA")
                + layoutBlockXml("ILB2", "BlockB")
                + layoutBlockXml("ILB3", "BlockC")
                + layoutBlockXml("ILB4", "Unmatched")
                + "</layoutblocks>"
                + "<blocks class='jmri.configurexml.BlockManagerXml'>"
                + "<block><systemName>IB:AUTO:0001</systemName><userName>BlockA</userName></block>"
                + "<block><systemName>IB:AUTO:0002</systemName><userName>BlockB</userName></block>"
                + "<block><systemName>IB:AUTO:0003</systemName><userName>BlockC</userName></block>"
                + "</blocks></layout-config>");

        Assertions.assertTrue(InstanceManager.getDefault(ConfigureManager.class).load(file.toFile()));
        LayoutBlockManager layoutBlocks = InstanceManager.getDefault(LayoutBlockManager.class);
        BlockManager blocks = InstanceManager.getDefault(BlockManager.class);
        List<String> names = List.of("BlockA", "BlockB", "BlockC");
        for (String name : names) {
            LayoutBlock layoutBlock = layoutBlocks.getByUserName(name);
            Block block = blocks.getByUserName(name);
            Assertions.assertNotNull(layoutBlock, name);
            Assertions.assertNotNull(block, name);
            Assertions.assertSame(block, layoutBlock.getBlock(), name);
        }
        LayoutBlock unmatched = layoutBlocks.getByUserName("Unmatched");
        Assertions.assertNotNull(unmatched);
        Assertions.assertNull(unmatched.getBlock());
        Assertions.assertNull(blocks.getByUserName("Unmatched"));
        Assertions.assertEquals(3, blocks.getNamedBeanSet().size());

        for (String name : names) {
            Block block = blocks.getByUserName(name);
            int count = block.getNumPropertyChangeListeners();
            var listeners = block.getPropertyChangeListenersByReference(name);
            Assertions.assertEquals(1, listeners.length, name);
            layoutBlocks.getByUserName(name).initializeLayoutBlock();
            Assertions.assertEquals(count, block.getNumPropertyChangeListeners(), name);
            Assertions.assertArrayEquals(listeners, block.getPropertyChangeListenersByReference(name), name);
        }
    }

    private static String layoutBlockXml(String systemName, String userName) {
        return "<layoutblock occupiedsense='2' trackcolor='darkGray' occupiedcolor='red'>"
                + "<systemName>" + systemName + "</systemName>"
                + "<userName>" + userName + "</userName></layoutblock>";
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.deregisterBlockManagerShutdownTask();
        JUnitUtil.tearDown();
    }
}

