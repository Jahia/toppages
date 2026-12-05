package org.jahia.modules;

import org.apache.http.NameValuePair;
import org.apache.http.client.utils.URIBuilder;
import org.jahia.modules.models.SiteConfiguration;
import org.jahia.modules.utils.ConfigurationUtil;
import org.jahia.modules.utils.HttpClientUtil;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRPropertyWrapper;
import org.jahia.services.content.decorator.JCRSiteNode;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TopPagesTest {

    private static final String REPORT_URL = "http://203.0.113.10/awstats.pl";
    private static final Set<String> STATS_HOST = Collections.singleton("203.0.113.10");

    /** Serves one report for every report request, and a titled page for every other request. */
    private static final class RecordingClient extends HttpClientUtil {
        private final String report;
        private final List<URI> reportRequests = new ArrayList<>();
        private final List<URI> pageRequests = new ArrayList<>();

        RecordingClient(String report) {
            this.report = report;
        }

        @Override
        public boolean testConnection(URIBuilder uriBuilder) {
            return true;
        }

        @Override
        public String getHtmlPage(URIBuilder uriBuilder) {
            URI uri;
            try {
                uri = uriBuilder.build();
            } catch (URISyntaxException e) {
                throw new IllegalStateException(e);
            }
            if (uri.getPath().endsWith("/awstats.pl")) {
                reportRequests.add(uri);
                return report;
            }
            pageRequests.add(uri);
            return "<html><head><title>Welcome home | Example</title></head><body></body></html>";
        }
    }

    private static final class TopPagesWithClient extends TopPages {
        private final RecordingClient client;
        private int clientsCreated;

        TopPagesWithClient(RecordingClient client) {
            this.client = client;
        }

        @Override
        HttpClientUtil newClient(Set<String> configuredHosts) {
            clientsCreated++;
            return client;
        }
    }

    private static String report(String... rows) {
        StringBuilder html = new StringBuilder("<html><body>"
                + "<table class=\"aws_data\"><tr><th>Pages-URL</th><th>Viewed</th></tr></table>"
                + "<table class=\"aws_data\"><tr><th>URL</th><th>Viewed</th></tr>");
        for (String row : rows) {
            html.append(row);
        }
        return html.append("</table></body></html>").toString();
    }

    private static String row(String href, int views) {
        return "<tr><td class=\"aws\"><a href=\"" + href + "\">" + href + "</a></td><td>" + views + "</td></tr>";
    }

    private static String rows(int count) {
        StringBuilder html = new StringBuilder();
        for (int i = 0; i < count; i++) {
            html.append(row("http://www.example.org/pages/page-" + i + ".html", 10000 - i));
        }
        return html.toString();
    }

    private static String parameter(URI uri, String name) {
        for (NameValuePair pair : new URIBuilder(uri).getQueryParams()) {
            if (pair.getName().equals(name)) {
                return pair.getValue();
            }
        }
        return null;
    }

    private static List<String> titles(JSONObject result) throws Exception {
        JSONArray pages = result.getJSONArray("topPages");
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < pages.length(); i++) {
            titles.add(pages.getJSONObject(i).getString("title"));
        }
        return titles;
    }

    @Test
    public void eachMonthReadsItsOwnReport() throws Exception {
        RecordingClient client = new RecordingClient(report(rows(3)));
        TopPagesWithClient topPages = new TopPagesWithClient(client);

        topPages.getTopPagesForNMonths(5, new URIBuilder(REPORT_URL), 3, false, null, STATS_HOST, new JSONArray());

        List<String> expected = new ArrayList<>();
        Calendar period = Calendar.getInstance();
        for (int i = 0; i < 3; i++) {
            expected.add(period.get(Calendar.YEAR) + "-" + (period.get(Calendar.MONTH) + 1));
            period.add(Calendar.MONTH, -1);
        }
        List<String> requested = new ArrayList<>();
        for (URI uri : client.reportRequests) {
            requested.add(parameter(uri, "year") + "-" + parameter(uri, "month"));
        }
        assertEquals(expected, requested);
    }

    @Test
    public void monthsAndResultsStayWithinTheirRanges() throws Exception {
        RecordingClient client = new RecordingClient(report(rows(150)));
        TopPagesWithClient topPages = new TopPagesWithClient(client);

        JSONObject result = topPages.getTopPagesForNMonths(1000, new URIBuilder(REPORT_URL), 1000, false, null,
                STATS_HOST, new JSONArray());

        assertEquals(TopPages.MAX_MONTHS, client.reportRequests.size());
        assertEquals(TopPages.MAX_RESULTS, result.getJSONArray("topPages").length());
    }

    @Test
    public void boundedKeepsValuesInRange() {
        assertEquals(1, TopPages.bounded(0, 24));
        assertEquals(1, TopPages.bounded(-5, 24));
        assertEquals(3, TopPages.bounded(3, 24));
        assertEquals(24, TopPages.bounded(24, 24));
        assertEquals(24, TopPages.bounded(Long.MAX_VALUE, 24));
    }

    @Test
    public void pageTitlesAreReadFromConfiguredHosts() throws Exception {
        RecordingClient client = new RecordingClient(report(
                row("http://203.0.113.10/pages/home.html", 500),
                row("http://www.example.net/pages/news-and-events.html", 300)));
        TopPagesWithClient topPages = new TopPagesWithClient(client);

        JSONObject result = topPages.getTopPagesForNMonths(5, new URIBuilder(REPORT_URL), 1, true, "|",
                STATS_HOST, new JSONArray());

        assertEquals(Arrays.asList("Welcome home", "News and events"), titles(result));
        assertEquals(1, client.pageRequests.size());
        assertEquals("203.0.113.10", client.pageRequests.get(0).getHost());
    }

    private static JCRPropertyWrapper property(boolean value) throws Exception {
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        when(property.getBoolean()).thenReturn(value);
        return property;
    }

    private static JCRPropertyWrapper property(long value) throws Exception {
        JCRPropertyWrapper property = mock(JCRPropertyWrapper.class);
        when(property.getLong()).thenReturn(value);
        return property;
    }

    private static JCRNodeWrapper componentWithOwnReportUrl(String awStatsUrl) throws Exception {
        JCRNodeWrapper node = mock(JCRNodeWrapper.class);
        when(node.getPath()).thenReturn("/sites/example/home/main/top-pages");
        when(node.isNodeType("jtopmix:topPages")).thenReturn(true);
        when(node.hasProperty(anyString())).thenReturn(true);
        when(node.getPropertyAsString("jahiaSite")).thenReturn("www");
        when(node.getPropertyAsString("awStatsUrl")).thenReturn(awStatsUrl);
        when(node.getPropertyAsString("includeFilter")).thenReturn("");
        when(node.getPropertyAsString("excludeFilter")).thenReturn("");
        when(node.getPropertyAsString("titleSeparator")).thenReturn("");
        JCRPropertyWrapper enabled = property(true);
        JCRPropertyWrapper disabled = property(false);
        JCRPropertyWrapper one = property(1L);
        JCRPropertyWrapper five = property(5L);
        when(node.getProperty("overrideConfig")).thenReturn(enabled);
        when(node.getProperty("titleFromHTML")).thenReturn(disabled);
        when(node.getProperty("nMonths")).thenReturn(one);
        when(node.getProperty("numberOfResults")).thenReturn(five);
        JCRSiteNode site = mock(JCRSiteNode.class);
        when(site.getAllServerNames()).thenReturn(Collections.singletonList("www.example.org"));
        when(node.getResolveSite()).thenReturn(site);
        return node;
    }

    private static ConfigurationUtil configurationWithReport(String reportUrl) {
        ConfigurationUtil configuration = mock(ConfigurationUtil.class);
        SiteConfiguration config = new SiteConfiguration("www", reportUrl, "", "", false, "");
        when(configuration.getSiteConfig("www")).thenReturn(config);
        when(configuration.getSiteConfigs()).thenReturn(Collections.singletonList(config));
        return configuration;
    }

    @Test
    public void componentReportUrlOnAConfiguredReportHostIsRead() throws Exception {
        RecordingClient client = new RecordingClient(report(row("http://www.example.org/pages/home.html", 5)));
        TopPagesWithClient topPages = new TopPagesWithClient(client);
        topPages.setConfigurationUtil(configurationWithReport(REPORT_URL));
        JCRNodeWrapper node = componentWithOwnReportUrl("http://203.0.113.10/cgi-bin/awstats.pl?config=intranet");

        topPages.updateTopPages(node);

        assertEquals(1, client.reportRequests.size());
        verify(node).setProperty("lastErrorReceived", "");
    }

    @Test
    public void componentReportUrlFollowsTheConfiguredReportHosts() throws Exception {
        RecordingClient client = new RecordingClient(report(row("http://www.example.org/pages/home.html", 5)));
        TopPagesWithClient topPages = new TopPagesWithClient(client);
        topPages.setConfigurationUtil(configurationWithReport(REPORT_URL));
        JCRNodeWrapper node = componentWithOwnReportUrl("http://198.51.100.20/awstats.pl");

        topPages.updateTopPages(node);

        assertEquals(0, topPages.clientsCreated);
        assertTrue(client.reportRequests.isEmpty());
        verify(node, never()).setProperty(eq("jsonResult"), anyString());
        verify(node).setProperty(eq("lastErrorReceived"), org.mockito.ArgumentMatchers.contains("Unable to connect to"));
    }

    @Test
    public void configuredHostsIncludeTheSiteServerNames() throws Exception {
        RecordingClient client = new RecordingClient(report(row("http://www.example.org/pages/home.html", 5)));
        final Set<String> seen = new HashSet<>();
        TopPages topPages = new TopPages() {
            @Override
            HttpClientUtil newClient(Set<String> configuredHosts) {
                seen.addAll(configuredHosts);
                return client;
            }
        };
        topPages.setConfigurationUtil(configurationWithReport(REPORT_URL));

        topPages.updateTopPages(componentWithOwnReportUrl(REPORT_URL));

        assertEquals(new HashSet<>(Arrays.asList("203.0.113.10", "www.example.org")), seen);
    }
}
