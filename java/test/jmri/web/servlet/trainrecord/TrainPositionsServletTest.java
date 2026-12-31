package jmri.web.servlet.trainrecord;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Locale;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import jmri.util.FileUtil;
import jmri.util.JUnitUtil;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link TrainPositionsServlet}.
 *
 * @author Keith Bruce Copyright (C) 2026
 */
public class TrainPositionsServletTest {

    @Test
    public void testPage() throws IOException {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getLocale()).thenReturn(Locale.ENGLISH);
        HttpServletResponse response = mock(HttpServletResponse.class);
        StringWriter page = new StringWriter();
        when(response.getWriter()).thenReturn(new PrintWriter(page));
        new TrainPositionsServlet().doGet(request, response);
        String html = page.toString();
        assertTrue(html.contains("<title>Train Positions</title>"), html);
        assertTrue(html.contains("href=\"/trainPositions\""), "in the page's own menu");
        assertTrue(html.contains("/js/trainPositions.js"));
        assertFalse(html.contains("%1$s"), "every value filled in");
        assertTrue(FileUtil.findURL("web/js/trainPositions.js") != null, "the script is there");
    }

    @BeforeEach
    public void setUp() {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }
}
