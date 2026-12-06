package com.tradesim.testing;

import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

public final class TrustedOriginRequests {

    public static final String ORIGIN = "http://localhost:5173";

    private TrustedOriginRequests() {
    }

    public static MockHttpServletRequestBuilder trustedPost(String path) {
        return post(path).header("Origin", ORIGIN);
    }
}
