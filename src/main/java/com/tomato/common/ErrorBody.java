package com.tomato.common;

import java.util.List;

/** The single error shape returned by every endpoint. */
public record ErrorBody(Error error) {

    public record Error(String code, String message, List<String> details) {
    }

    public static ErrorBody of(String code, String message) {
        return new ErrorBody(new Error(code, message, List.of()));
    }

    public static ErrorBody of(String code, String message, List<String> details) {
        return new ErrorBody(new Error(code, message, details));
    }
}
