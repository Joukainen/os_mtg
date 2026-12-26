package org.osswe.mtg.network;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Refuses requests with more in them than any page sends, before anything is read. Otherwise a few of them could fill the memory. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
final class RequestSizeFilter extends OncePerRequestFilter {
    /** The largest is a deck with its sideboard, or the text of a problem. */
    static final long MOST_BYTES = 64_000;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        // Browsers always say how much they send. Without it, there would be no limit.
        if (request.getHeader("Transfer-Encoding") != null) response.setStatus(HttpServletResponse.SC_LENGTH_REQUIRED);
        else if (request.getContentLengthLong() > MOST_BYTES) response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
        else chain.doFilter(request, response);
    }
}
