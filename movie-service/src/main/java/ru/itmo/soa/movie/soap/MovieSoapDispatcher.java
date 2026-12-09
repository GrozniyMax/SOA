package ru.itmo.soa.movie.soap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import javax.validation.Validator;
import ru.itmo.soa.movie.controller.MoviesApiController;
import ru.itmo.soa.movie.dto.DirectorsHumiliateRequest;
import ru.itmo.soa.movie.dto.MovieRequest;
import ru.itmo.soa.movie.dto.MovieSearchRequest;
import ru.itmo.soa.movie.service.exception.InvalidMovieDataException;
import ru.itmo.soa.movie.service.exception.InvalidSearchFilterException;
import ru.itmo.soa.movie.service.exception.MovieNotFoundException;

import java.util.Map;
import java.util.Set;

/** Bridges the transport-neutral SOAP operation to the existing movie use cases. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MovieSoapDispatcher {

    private final MoviesApiController controller;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public MovieSoapResponse invoke(String operation, String pathParameter, String query, String body,
            String contentType, String accept) {
        try {
            if (!acceptsJson(accept)) {
                return error(406, "only application/json is supported");
            }
            if (requiresJsonBody(operation) && !isJson(contentType)) {
                return error(415, "request body must use application/json");
            }
            ResponseEntity<?> response = dispatch(operation, pathParameter, query, body);
            String json = response.getBody() == null ? "" : objectMapper.writeValueAsString(response.getBody());
            String location = response.getHeaders().getFirst("Location");
            return new MovieSoapResponse(response.getStatusCodeValue(), location, json);
        } catch (MovieNotFoundException e) {
            return error(404, e.getMessage());
        } catch (InvalidMovieDataException e) {
            return error(422, e.getMessage());
        } catch (ConstraintViolationException e) {
            int status = "addMovie".equals(operation) || "updateMovie".equals(operation) ? 422 : 400;
            String message = e.getConstraintViolations().stream()
                    .map(ConstraintViolation::getMessage)
                    .collect(java.util.stream.Collectors.joining("; "));
            return error(status, message);
        } catch (InvalidSearchFilterException | IllegalArgumentException e) {
            return error(400, e.getMessage());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return error(400, "invalid JSON request body");
        } catch (Exception e) {
            log.error("Unhandled SOAP operation {}", operation, e);
            return error(500, "internal server error");
        }
    }

    private boolean acceptsJson(String accept) {
        return accept == null || accept.isBlank() || accept.contains("*/*")
                || accept.toLowerCase(java.util.Locale.ROOT).contains("application/json");
    }

    private boolean isJson(String contentType) {
        return contentType != null && contentType.toLowerCase(java.util.Locale.ROOT)
                .startsWith("application/json");
    }

    private boolean requiresJsonBody(String operation) {
        return "addMovie".equals(operation) || "updateMovie".equals(operation)
                || "searchMovies".equals(operation) || "humiliateDirectors".equals(operation);
    }

    private ResponseEntity<?> dispatch(String operation, String pathParameter, String query, String body) throws Exception {
        Map<String, Object> parameters = objectMapper.readValue(query,
                new TypeReference<Map<String, Object>>() { });
        if ("addMovie".equals(operation)) {
            return controller.addMovie(read(body, MovieRequest.class));
        }
        if ("searchMovies".equals(operation)) {
            return controller.searchMovies(read(body, MovieSearchRequest.class));
        }
        if ("humiliateDirectors".equals(operation)) {
            return controller.humiliateDirectors(read(body, DirectorsHumiliateRequest.class));
        }
        if ("getMovieWithMaxTagline".equals(operation)) {
            return controller.getMovieWithMaxTagline();
        }
        if ("getMoviesByDirectorGreaterThan".equals(operation)) {
            return controller.getMoviesByDirectorGreaterThan(
                    stringParameter(parameters, "director"), integerParameter(parameters, "page"),
                    integerParameter(parameters, "size"));
        }
        if ("getUniqueGenres".equals(operation)) {
            return controller.getUniqueGenres(integerParameter(parameters, "page"),
                    integerParameter(parameters, "size"));
        }
        if ("getMovieById".equals(operation) || "updateMovie".equals(operation)
                || "deleteMovie".equals(operation)) {
            int id = Integer.parseInt(pathParameter);
            if (id < 1) {
                throw new IllegalArgumentException("id must be greater than 0");
            }
            if ("getMovieById".equals(operation)) {
                return controller.getMovieById(id);
            }
            if ("updateMovie".equals(operation)) {
                return controller.updateMovie(id, read(body, MovieRequest.class));
            }
            if ("deleteMovie".equals(operation)) {
                return controller.deleteMovie(id);
            }
        }
        if ("methodNotAllowed".equals(operation)) {
            return ResponseEntity.status(405).body(Map.of("status", 405, "message", "method not allowed"));
        }
        return ResponseEntity.status(404).body(Map.of("status", 404, "message", "not found"));
    }

    private <T> T read(String body, Class<T> type) throws Exception {
        T value = objectMapper.readValue(body, type);
        Set<ConstraintViolation<T>> violations = validator.validate(value);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        return value;
    }

    private String stringParameter(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException("required query parameter is missing: " + name);
        }
        return value.toString();
    }

    private Integer integerParameter(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        return value == null ? null : Integer.valueOf(value.toString());
    }

    private MovieSoapResponse error(int status, String message) {
        try {
            return new MovieSoapResponse(status, null,
                    objectMapper.writeValueAsString(Map.of("status", status, "message", message)));
        } catch (Exception ignored) {
            return new MovieSoapResponse(500, null,
                    "{\"status\":500,\"message\":\"internal server error\"}");
        }
    }

    public static final class MovieSoapResponse {
        private final int status;
        private final String location;
        private final String body;

        MovieSoapResponse(int status, String location, String body) {
            this.status = status;
            this.location = location;
            this.body = body;
        }

        public int getStatus() { return status; }
        public String getLocation() { return location; }
        public String getBody() { return body; }
    }
}
