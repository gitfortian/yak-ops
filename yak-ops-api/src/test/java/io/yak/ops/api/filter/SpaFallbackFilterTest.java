package io.yak.ops.api.filter;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import javax.servlet.FilterChain;
import javax.servlet.RequestDispatcher;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.Test;

/** Verifies SPA deep links are forwarded to index.html while API calls are untouched. */
class SpaFallbackFilterTest {

    @Test
    void forwardsHtmlDeepLinksToIndex() throws Exception {
        HttpServletRequest request = request("GET", "/yak-ops/data-mining/tasks", "/yak-ops", "text/html");
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);
        RequestDispatcher dispatcher = mock(RequestDispatcher.class);
        when(request.getRequestDispatcher("/index.html")).thenReturn(dispatcher);

        new SpaFallbackFilter().doFilter(request, response, chain);

        verify(dispatcher).forward(request, response);
        verify(chain, never()).doFilter(request, response);
    }

    @Test
    void leavesApiJsonRequestsUntouched() throws Exception {
        HttpServletRequest request = request("GET", "/yak-ops/projects/1/data-mining/tasks", "/yak-ops",
                "application/json");
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        new SpaFallbackFilter().doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(request, never()).getRequestDispatcher("/index.html");
    }

    @Test
    void leavesNonGetAndBackendLoginPathsUntouched() throws Exception {
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);

        HttpServletRequest post = request("POST", "/yak-ops/data-mining/tasks", "/yak-ops", "text/html");
        new SpaFallbackFilter().doFilter(post, response, chain);
        verify(chain).doFilter(post, response);

        HttpServletRequest sso = request("GET", "/yak-ops/login/sso", "/yak-ops", "text/html");
        new SpaFallbackFilter().doFilter(sso, response, chain);
        verify(chain).doFilter(sso, response);
        verify(sso, never()).getRequestDispatcher("/index.html");
    }

    private HttpServletRequest request(String method, String uri, String contextPath, String accept) {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getMethod()).thenReturn(method);
        when(request.getRequestURI()).thenReturn(uri);
        when(request.getContextPath()).thenReturn(contextPath);
        when(request.getHeader("Accept")).thenReturn(accept);
        return request;
    }
}
