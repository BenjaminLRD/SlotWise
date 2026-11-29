package com.slotwise.common.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.slotwise.common.exception.ApplicationException;

/** Renders friendly error pages for failures in the Thymeleaf controllers (package {@code com.slotwise.web}). */
@ControllerAdvice(basePackages = "com.slotwise.web")
class WebExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(WebExceptionHandler.class);

    @ExceptionHandler(ApplicationException.class)
    String handleApplication(ApplicationException ex, Model model, jakarta.servlet.http.HttpServletResponse response) {
        return render(ex.status(), ex.getMessage(), model, response);
    }

    @ExceptionHandler(AccessDeniedException.class)
    String handleAccessDenied(Model model, jakarta.servlet.http.HttpServletResponse response) {
        return render(HttpStatus.FORBIDDEN, null, model, response);
    }

    /** A malformed id, enum or date in a URL or form is the client's mistake, not a server error. */
    @ExceptionHandler({ TypeMismatchException.class, MissingServletRequestParameterException.class })
    String handleBadRequest(Exception ex, Model model, jakarta.servlet.http.HttpServletResponse response) {
        return render(HttpStatus.BAD_REQUEST, "The request contains an invalid or missing value.", model, response);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    String handleIntegrity(DataIntegrityViolationException ex, Model model, jakarta.servlet.http.HttpServletResponse response) {
        DatabaseErrors.warnIntegrity(log, "Data integrity violation", ex);
        return render(HttpStatus.CONFLICT, "The request conflicts with existing data.", model, response);
    }

    @ExceptionHandler(Exception.class)
    String handleUnexpected(Exception ex, Model model, jakarta.servlet.http.HttpServletResponse response) {
        DatabaseErrors.error(log, "Unexpected error while rendering a page", ex);
        return render(HttpStatus.INTERNAL_SERVER_ERROR, null, model, response);
    }

    private static String render(HttpStatus status, String message, Model model,
            jakarta.servlet.http.HttpServletResponse response) {
        response.setStatus(status.value());
        model.addAttribute("status", status.value());
        model.addAttribute("message", message);
        return "error";
    }
}
