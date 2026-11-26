package app.goldexpay.api;

import app.goldexpay.ledger.LedgerException;
import app.goldexpay.ledger.LedgerException.Kind;
import app.goldexpay.payments.PaymentException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns refusals into clear answers in one standard shape (RFC 9457 problem details). */
@RestControllerAdvice
public class ApiErrors {

    @ExceptionHandler(LedgerException.class)
    ProblemDetail ledger(LedgerException refused) {
        return problem(refused.kind(), refused.getMessage());
    }

    @ExceptionHandler(PaymentException.class)
    ProblemDetail payment(PaymentException refused) {
        return problem(refused.kind(), refused.getMessage());
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ProblemDetail missingHeader(MissingRequestHeaderException missing) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Send the " + missing.getHeaderName() + " header.");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail unreadable(HttpMessageNotReadableException unreadable) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "The request body could not be read as JSON.");
    }

    private static ProblemDetail problem(Kind kind, String message) {
        HttpStatus status = switch (kind) {
            case INVALID -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        return ProblemDetail.forStatusAndDetail(status, message);
    }
}
