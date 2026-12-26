package jmri.web.servlet.permission;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import javax.servlet.ReadListener;
import javax.servlet.ServletInputStream;
import javax.servlet.http.Cookie;

import jmri.InstanceManager;
import jmri.PermissionManager;
import jmri.util.JUnitUtil;
import jmri.util.web.MockServletExchange;

import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;

/**
 * Tests for the jmri.web.servlet.permission.PermissionServlet class: the login and logout of a browser.
 *
 * @author Keith Bruce (C) 2026
 */
public class PermissionServletTest {

    private PermissionManager manager;

    @Test
    public void testLoginSetsCookie() throws Exception {
        MockServletExchange exchange = login("testpass", null);

        String sessionId = getSessionIdSentTo(exchange);
        assertTrue(manager.isRemotelyLoggedIn(sessionId), "The cookie has the ID of a logged in session");
    }

    /**
     * A browser that already has a session cookie, from an earlier login or from someone else, gets a new one.
     */
    @Test
    public void testLoginReplacesCookie() throws Exception {
        MockServletExchange exchange = login("testpass", "chosen-by-someone-else");

        String sessionId = getSessionIdSentTo(exchange);
        assertNotEquals("chosen-by-someone-else", sessionId);
        assertTrue(manager.isRemotelyLoggedIn(sessionId), "The new cookie has the ID of a logged in session");
        assertFalse(manager.isRemotelyLoggedIn("chosen-by-someone-else"), "The old cookie is not logged in");
    }

    @Test
    public void testFailedLoginSetsNoCookie() throws Exception {
        MockServletExchange exchange = login("wrongpass", "old-cookie");

        verify(exchange.getResponse(), never()).addCookie(any());
        assertFalse(manager.isRemotelyLoggedIn("old-cookie"));
    }

    @Test
    public void testLogout() throws Exception {
        String sessionId = getSessionIdSentTo(login("testpass", null));

        MockServletExchange exchange = new MockServletExchange(MockServletExchange.GET, "/permission/logout");
        when(exchange.getRequest().getCookies()).thenReturn(new Cookie[]{new Cookie("sessionId", sessionId)});
        new PermissionServlet().doGet(exchange.getRequest(), exchange.getResponse());

        assertFalse(manager.isRemotelyLoggedIn(sessionId), "The session is logged out");
    }

    /**
     * Post the login form as a browser does.
     *
     * @param password the password typed in the form
     * @param cookie   the session ID the browser already has, or null if it has none
     * @return the request and its response
     */
    private MockServletExchange login(String password, String cookie) throws Exception {
        MockServletExchange exchange = new MockServletExchange(MockServletExchange.POST, "/permission/login");
        byte[] form = ("username=testuser&password=" + password).getBytes(StandardCharsets.UTF_8);
        when(exchange.getRequest().getContentLength()).thenReturn(form.length);
        when(exchange.getRequest().getInputStream()).thenReturn(new FormInputStream(form));
        if (cookie != null) {
            when(exchange.getRequest().getCookies()).thenReturn(new Cookie[]{new Cookie("sessionId", cookie)});
        }
        new PermissionServlet().doPost(exchange.getRequest(), exchange.getResponse());
        return exchange;
    }

    private static String getSessionIdSentTo(MockServletExchange exchange) {
        ArgumentCaptor<Cookie> cookie = ArgumentCaptor.forClass(Cookie.class);
        verify(exchange.getResponse()).addCookie(cookie.capture());
        assertEquals("sessionId", cookie.getValue().getName());
        return cookie.getValue().getValue();
    }

    @BeforeEach
    public void setUp() throws Exception {
        JUnitUtil.setUp();
        JUnitUtil.resetProfileManager();
        manager = InstanceManager.getDefault(PermissionManager.class);
        manager.addUser("testuser", "testpass");
    }

    @AfterEach
    public void tearDown() {
        JUnitUtil.tearDown();
    }

    /** The body of a posted form. */
    private static class FormInputStream extends ServletInputStream {

        private final ByteArrayInputStream form;

        FormInputStream(byte[] form) {
            this.form = new ByteArrayInputStream(form);
        }

        @Override
        public int read() {
            return form.read();
        }

        @Override
        public boolean isFinished() {
            return form.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            // not used: the servlet reads the form at once
        }
    }

}
