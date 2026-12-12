package com.ft.forma.appupdate;

/** GitHub could not be reached, answered with an error, or answered with something unreadable. Internal only. */
public class GithubUnavailableException extends RuntimeException {
    public GithubUnavailableException(String message) { super(message); }
    public GithubUnavailableException(String message, Throwable cause) { super(message, cause); }
}
