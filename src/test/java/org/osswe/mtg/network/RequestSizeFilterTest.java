package org.osswe.mtg.network;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class RequestSizeFilterTest {
    private static int answer(int bytes, boolean chunked) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/decks");
        request.setContent(new byte[bytes]);
        if (chunked) request.addHeader("Transfer-Encoding", "chunked");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new RequestSizeFilter().doFilter(request, response, chain);
        assertEquals(response.getStatus() == 200, chain.getRequest() != null);
        return response.getStatus();
    }

    @Test
    void onlyRequestsOfAnOrdinarySizeAreRead() throws Exception {
        assertEquals(200, answer(0, false));
        assertEquals(200, answer((int) RequestSizeFilter.MOST_BYTES, false));
        assertEquals(413, answer((int) RequestSizeFilter.MOST_BYTES + 1, false));
        assertEquals(411, answer(10, true));
    }
}
