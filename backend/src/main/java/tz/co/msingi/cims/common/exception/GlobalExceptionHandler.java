package tz.co.msingi.cims.common.exception;

import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/** Maps exceptions to RFC 7807 problem responses with a stable "code" property. */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail notFound(NotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(BusinessRuleException.class)
    public ProblemDetail businessRule(BusinessRuleException ex) {
        ProblemDetail pd = problem(HttpStatus.UNPROCESSABLE_CONTENT, ex.getCode(), ex.getMessage());
        if (ex.getDetails() != null) pd.setProperty("details", ex.getDetails());
        return pd;
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation(MethodArgumentNotValidException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(e -> errors.putIfAbsent(e.getField(), withField(e.getField(), e.getDefaultMessage())));
        ex.getBindingResult().getGlobalErrors().forEach(e -> errors.putIfAbsent(e.getObjectName(), e.getDefaultMessage()));
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please correct the highlighted values");
        pd.setProperty("errors", errors);
        return pd;
    }

    /** A body that cannot be read, e.g. a value that is not one of the allowed choices. */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ProblemDetail unreadable(org.springframework.http.converter.HttpMessageNotReadableException ex) {
        // b285: any value of the wrong kind (text for a number, an unknown choice, a bad date) names the field
        String detail = ex.getCause() instanceof tools.jackson.databind.exc.MismatchedInputException f && !f.getPath().isEmpty()
                ? "Invalid value for " + lower(humanise(pathOf(f.getPath()))) + "." : "The request could not be read";
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", detail);
    }

    /** b285: checks on request parameters (@Validated controllers): one message per parameter, with its name. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail constraint(ConstraintViolationException ex) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getConstraintViolations().forEach(v -> {
            String field = null;
            for (jakarta.validation.Path.Node n : v.getPropertyPath()) field = n.getName();
            errors.putIfAbsent(String.valueOf(field), withField(String.valueOf(field), v.getMessage()));
        });
        ProblemDetail pd = problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please correct the highlighted values");
        pd.setProperty("errors", errors);
        return pd;
    }

    /** b285: a query or path value of the wrong kind (e.g. ?status=SOMETHING, a word where a number goes) is the caller's error. */
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ProblemDetail typeMismatch(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex) {
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid value for " + lower(humanise(ex.getName())) + ".");
    }

    @ExceptionHandler({org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.web.multipart.support.MissingServletRequestPartException.class})
    public ProblemDetail missingParameter(Exception ex) {
        String name = ex instanceof org.springframework.web.bind.MissingServletRequestParameterException m ? m.getParameterName()
                : ((org.springframework.web.multipart.support.MissingServletRequestPartException) ex).getRequestPartName();
        return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", humanise(name) + " is required.");
    }

    @ExceptionHandler(org.springframework.web.HttpMediaTypeNotSupportedException.class)
    public ProblemDetail mediaType(org.springframework.web.HttpMediaTypeNotSupportedException ex) {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "VALIDATION_FAILED", "This address does not accept that kind of content.");
    }

    private static String lower(String s) {
        return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    /** "nextOfKinPhone" -> "Next of kin phone"; "dates[0].dueDate" -> "Dates 1 due date". */
    static String humanise(String field) {
        if (field == null || field.isBlank()) return "a value";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[(\\d+)]").matcher(field);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, " " + (Integer.parseInt(m.group(1)) + 1));
        m.appendTail(sb);
        String s = sb.toString().replace('.', ' ').replace('_', ' ').replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? "a value" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Standard messages ("must not be blank", "size must be between 0 and 120") get the field's name in front; own messages stay. */
    static String withField(String field, String message) {
        if (message == null || message.isBlank()) return humanise(field) + " is invalid";
        return Character.isLowerCase(message.charAt(0)) ? humanise(field) + ": " + message : message;
    }

    private static String pathOf(java.util.List<tools.jackson.core.JacksonException.Reference> path) {
        StringBuilder sb = new StringBuilder();
        for (var ref : path) {
            if (ref.getPropertyName() != null) sb.append(sb.isEmpty() ? "" : ".").append(ref.getPropertyName());
            else if (ref.getIndex() >= 0) sb.append('[').append(ref.getIndex()).append(']');
        }
        return sb.toString();
    }

    @ExceptionHandler({BadCredentialsException.class})
    public ProblemDetail badCredentials(BadCredentialsException ex) {
        return problem(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", ex.getMessage());
    }

    @ExceptionHandler(LockedException.class)
    public ProblemDetail locked(LockedException ex) {
        return problem(HttpStatus.UNAUTHORIZED, "ACCOUNT_LOCKED", ex.getMessage());
    }

    @ExceptionHandler(tz.co.msingi.cims.platform.pages.PageTurnedOffException.class)
    public ProblemDetail pageOff(tz.co.msingi.cims.platform.pages.PageTurnedOffException ex) {
        ProblemDetail pd = problem(HttpStatus.FORBIDDEN, "PAGE_TURNED_OFF", ex.getMessage());
        pd.setProperty("page", ex.off().page());
        pd.setProperty("reason", ex.off().reason());
        return pd;
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail denied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "You do not have permission to perform this action");
    }

    @ExceptionHandler(tz.co.msingi.cims.integration.necta.NectaUnavailableException.class)
    public ProblemDetail nectaUnavailable(tz.co.msingi.cims.integration.necta.NectaUnavailableException ex) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "NECTA_UNAVAILABLE", ex.getMessage());
    }

    @ExceptionHandler(tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException.class)
    public ProblemDetail nactvetUnavailable(tz.co.msingi.cims.integration.nactvet.NactvetUnavailableException ex) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "NACTVET_UNAVAILABLE", ex.getMessage());
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ProblemDetail tooMany(TooManyRequestsException ex) {
        return problem(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_REQUESTS", ex.getMessage());
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    public ProblemDetail tooLarge(org.springframework.web.multipart.MaxUploadSizeExceededException ex) {
        return problem(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "The file is too large. Save it smaller and try again.");
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ProblemDetail conflict(ObjectOptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "CONCURRENT_UPDATE", "The record was changed by someone else. Reload and try again.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail integrity(DataIntegrityViolationException ex) {
        String cause = String.valueOf(ex.getMostSpecificCause().getMessage());
        log.warn("Data integrity violation: {}", cause);
        // b125: say what is already there when the database names it
        String what = cause.contains("uq_user_accounts_phone") || cause.contains("uq_user_accounts_username") ? "That phone number already belongs to another account."
                : cause.contains("uq_user_accounts_email") ? "That e-mail already belongs to another account."
                : cause.contains("uq_applications_window") ? "This applicant already has an application in this admission window."
                : "The request conflicts with existing data (duplicate or invalid reference).";
        // b285: values the database refuses are the caller's to correct (400), with the limit or the field where the database names it
        java.util.regex.Matcher tooLong = java.util.regex.Pattern.compile("value too long for type character(?: varying)?\\((\\d+)\\)").matcher(cause);
        if (tooLong.find()) {
            return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "A value is too long: at most " + tooLong.group(1)
                    + " characters are kept. Shorten it and try again.");
        }
        java.util.regex.Matcher notNull = java.util.regex.Pattern.compile("null value in column \"([a-z0-9_]+)\"").matcher(cause);
        if (notNull.find()) {
            return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", humanise(notNull.group(1).replaceAll("_id$", "")) + " is required.");
        }
        if (cause.contains("violates check constraint")) {
            return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "A value is outside what is allowed here. Check the entries and try again.");
        }
        return problem(HttpStatus.CONFLICT, "DATA_CONFLICT", what);
    }

    /** A path that does not exist is a 404, not an error to log. */
    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,
            org.springframework.web.HttpRequestMethodNotSupportedException.class})
    public ProblemDetail noSuchPath(Exception ex) {
        if (ex instanceof org.springframework.web.HttpRequestMethodNotSupportedException) {
            return problem(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "This address does not accept that request.");
        }
        return problem(HttpStatus.NOT_FOUND, "NOT_FOUND", "No such address.");
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception ex) {
        log.error("Unexpected error", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Something went wrong. Please try again or contact support.");
    }

    private static ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(status.getReasonPhrase());
        pd.setProperty("code", code);
        return pd;
    }
}
