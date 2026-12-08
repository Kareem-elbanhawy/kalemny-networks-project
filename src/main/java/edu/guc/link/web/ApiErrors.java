package edu.guc.link.web;

import edu.guc.link.service.ChatException;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
public class ApiErrors {
    @ExceptionHandler(ChatException.class)
    public ResponseEntity<?> applicationError(ChatException error) {
        return ResponseEntity.status(error.status).body(Map.of("error", error.getMessage()));
    }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<?> malformedJson() {
        return ResponseEntity.badRequest().body(Map.of("error", "Invalid request format."));
    }
}
