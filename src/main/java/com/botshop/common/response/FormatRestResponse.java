package com.botshop.common.response;

import com.botshop.common.annotation.ApiMessage;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

@RestControllerAdvice
public class FormatRestResponse implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType,
                                  MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {

        HttpServletResponse servletResponse = ((ServletServerHttpResponse) response).getServletResponse();
        int statusCode = servletResponse.getStatus();

        // Bypass for Springdoc Swagger endpoints and String responses to avoid ClassCastException
        String path = request.getURI().getPath();
        if (path.startsWith("/v3/api-docs") || path.startsWith("/api-docs") || path.startsWith("/swagger-ui") || body instanceof String || body instanceof byte[]) {
            return body;
        }

        if (body instanceof RestResponse || statusCode >= 400) {
            return body; // GlobalExceptionHandler already wrapped errors
        }

        RestResponse<Object> wrappedResponse = new RestResponse<>();
        wrappedResponse.setStatusCode(statusCode);
        wrappedResponse.setData(body);

        ApiMessage apiMessage = returnType.getMethodAnnotation(ApiMessage.class);
        wrappedResponse.setMessage(apiMessage != null ? apiMessage.value() : "Success");

        return wrappedResponse;
    }
}
