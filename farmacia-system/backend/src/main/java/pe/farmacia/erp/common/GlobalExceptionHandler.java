package pe.farmacia.erp.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Formato unico de error compatible con RFC 7807 (skill api-design-conventions #4)
 * y con el campo 'message' consumido por el POS.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                "type", "https://farmacia.pe/errors/access-denied",
                "title", "Acceso Denegado",
                "status", 403,
                "code", "ACCESS_DENIED",
                "detail", ex.getMessage() != null ? ex.getMessage() : "Forbidden",
                "message", "No tiene permisos suficientes para ejecutar esta operación.",
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Map<String, Object>> handleAuthentication(AuthenticationException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(
                "type", "https://farmacia.pe/errors/unauthorized",
                "title", "No Autenticado",
                "status", 401,
                "code", "UNAUTHORIZED",
                "detail", ex.getMessage() != null ? ex.getMessage() : "Unauthorized",
                "message", "Sesión expirada o credenciales inválidas. Inicie sesión nuevamente.",
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Map<String, Object>> handleBusiness(BusinessException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "type", "https://farmacia.pe/errors/business-rule",
                "title", "Regla de Negocio Farmacéutica",
                "status", 400,
                "code", "BUSINESS_RULE_VIOLATION",
                "detail", ex.getMessage(),
                "message", ex.getMessage(),
                "timestamp", OffsetDateTime.now().toString()
        ));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneral(Exception ex) {
        log.error("Error no controlado en la API", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                "type", "https://farmacia.pe/errors/internal-error",
                "title", "Error Interno del Servidor",
                "status", 500,
                "code", "INTERNAL_SERVER_ERROR",
                "detail", "Error interno procesando la solicitud",
                "message", "No se pudo completar la operación. Verifique los datos e intente nuevamente.",
                "timestamp", OffsetDateTime.now().toString()
        ));
    }
}
