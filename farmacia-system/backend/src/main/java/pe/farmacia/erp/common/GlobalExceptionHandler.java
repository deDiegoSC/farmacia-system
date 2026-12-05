package pe.farmacia.erp.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Formato unico de error compatible con RFC 7807 (skill api-design-conventions #4)
 * y con el campo 'message' consumido por el POS.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private ResponseEntity<Map<String, Object>> problem(
            HttpStatus status,
            String type,
            String title,
            String code,
            String detail,
            String message
    ) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Map.of(
                        "type", type,
                        "title", title,
                        "status", status.value(),
                        "code", code,
                        "detail", detail != null ? detail : title,
                        "message", message != null ? message : title,
                        "timestamp", OffsetDateTime.now().toString()
                ));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex) {
        return problem(
                HttpStatus.FORBIDDEN,
                "https://farmacia.pe/errors/access-denied",
                "Acceso Denegado",
                "ACCESS_DENIED",
                ex.getMessage() != null ? ex.getMessage() : "Forbidden",
                "No tiene permisos suficientes para ejecutar esta operación."
        );
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Map<String, Object>> handleAuthentication(AuthenticationException ex) {
        return problem(
                HttpStatus.UNAUTHORIZED,
                "https://farmacia.pe/errors/unauthorized",
                "No Autenticado",
                "UNAUTHORIZED",
                ex.getMessage() != null ? ex.getMessage() : "Unauthorized",
                "Sesión expirada o credenciales inválidas. Inicie sesión nuevamente."
        );
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> handleBusiness(BusinessException ex) {
        return problem(
                HttpStatus.BAD_REQUEST,
                "https://farmacia.pe/errors/business-rule",
                "Regla de Negocio Farmacéutica",
                "BUSINESS_RULE_VIOLATION",
                ex.getMessage(),
                ex.getMessage()
        );
    }

    @ExceptionHandler(EmptyResultDataAccessException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(EmptyResultDataAccessException ex) {
        return problem(
                HttpStatus.NOT_FOUND,
                "https://farmacia.pe/errors/not-found",
                "Recurso No Encontrado",
                "NOT_FOUND",
                "El recurso solicitado no existe o no está disponible.",
                "El registro solicitado no fue encontrado."
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrity(DataIntegrityViolationException ex) {
        log.warn("Conflicto de integridad en la BD: {}", ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : ex.getMessage());
        return problem(
                HttpStatus.CONFLICT,
                "https://farmacia.pe/errors/data-conflict",
                "Conflicto de Integridad de Datos",
                "DATA_CONFLICT",
                "La operación entra en conflicto con registros o restricciones existentes.",
                "Conflicto de datos: el documento, código o registro ya existe o viola una restricción."
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        List<Map<String, String>> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> Map.of(
                        "field", fe.getField(),
                        "message", fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "Valor inválido"
                ))
                .toList();
        String summaryMessage = fieldErrors.isEmpty()
                ? "Error de validación en los datos enviados."
                : fieldErrors.get(0).get("message");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "https://farmacia.pe/errors/validation-error");
        body.put("title", "Error de Validación");
        body.put("status", 400);
        body.put("code", "VALIDATION_ERROR");
        body.put("detail", summaryMessage);
        body.put("message", summaryMessage);
        body.put("errors", fieldErrors);
        body.put("timestamp", OffsetDateTime.now().toString());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadable(HttpMessageNotReadableException ex) {
        return problem(
                HttpStatus.BAD_REQUEST,
                "https://farmacia.pe/errors/invalid-payload",
                "Solicitud Inválida",
                "INVALID_PAYLOAD",
                "El formato del cuerpo JSON o los tipos de datos son inválidos.",
                "Formato de solicitud inválido. Verifique los datos enviados."
        );
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneral(Exception ex) {
        log.error("Error no controlado en la API", ex);
        return problem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "https://farmacia.pe/errors/internal-error",
                "Error Interno del Servidor",
                "INTERNAL_SERVER_ERROR",
                "Error interno procesando la solicitud",
                "No se pudo completar la operación. Verifique los datos e intente nuevamente."
        );
    }
}
