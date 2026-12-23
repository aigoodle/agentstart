package io.aigoodle.web.common;

import io.aigoodle.api.ApiResponse;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 参数缺失异常依赖 Servlet API，单独在 MVC 宿主中注册，响应格式复用全局处理器。 */
@RestControllerAdvice
@Order(-1)
@org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication(
        type = org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type.SERVLET)
public class ServletInputExceptionHandler {
    private final GlobalExceptionHandler errors;

    public ServletInputExceptionHandler(GlobalExceptionHandler errors) {
        this.errors = errors;
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<?>> missingParameter(MissingServletRequestParameterException failure) {
        return errors.handleInput(failure);
    }
}
