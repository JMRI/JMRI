package jmri.web.servlet.trainrecord;

import static jmri.web.servlet.ServletUtil.UTF8_TEXT_HTML;

import java.io.IOException;

import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import jmri.InstanceManager;
import jmri.util.FileUtil;
import jmri.web.servlet.ServletUtil;

import org.openide.util.lookup.ServiceProvider;

/**
 * The Train Positions web page: where train tracking has each train, kept up to
 * date in the browser from the JSON server's train records. It only shows them.
 *
 * @author Keith Bruce Copyright (C) 2026
 * @since 5.19.4
 */
@WebServlet(name = "TrainPositionsServlet", urlPatterns = {"/trainPositions"})
@ServiceProvider(service = HttpServlet.class)
public class TrainPositionsServlet extends HttpServlet {

    /** {@inheritDoc} */
    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        ServletUtil util = InstanceManager.getDefault(ServletUtil.class);
        response.setHeader("Connection", "Keep-Alive"); // NOI18N
        response.setContentType(UTF8_TEXT_HTML);
        response.getWriter().print(String.format(request.getLocale(),
                FileUtil.readURL(FileUtil.findURL(Bundle.getMessage(request.getLocale(), "TrainPositions.html"))),
                Bundle.getMessage(request.getLocale(), "TrainPositionsTitle"),
                util.getNavBar(request.getLocale(), "/trainPositions"), // NOI18N
                util.getRailroadName(false),
                util.getFooter(request.getLocale(), "/trainPositions"))); // NOI18N
    }

    /** {@inheritDoc} */
    @Override
    public String getServletInfo() {
        return "Train Positions Servlet";
    }
}
