package com.ft.forma.ai;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

/** Tiny seam over the HTTP client so adapters can be tested without a network. */
public interface HttpTransport {

    /** Header names in {@code headers} are lower-case. */
    record Result(int status, String body, Map<String, String> headers) {
        public String header(String name) {
            return headers == null ? null : headers.get(name.toLowerCase());
        }
    }

    Result post(String url, Map<String, String> headers, String body, Duration timeout) throws IOException;
}
