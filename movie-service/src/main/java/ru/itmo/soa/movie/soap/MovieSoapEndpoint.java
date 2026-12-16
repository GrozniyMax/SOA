package ru.itmo.soa.movie.soap;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import ru.itmo.soa.movie.controller.mapper.MovieApiMapper;
import ru.itmo.soa.movie.domain.*;
import ru.itmo.soa.movie.dto.DirectorsHumiliateRequest;
import ru.itmo.soa.movie.dto.DirectorsHumiliationResult;
import ru.itmo.soa.movie.dto.GenrePage;
import ru.itmo.soa.movie.dto.MoviePage;
import ru.itmo.soa.movie.dto.MovieRequest;
import ru.itmo.soa.movie.dto.MovieSearchRequest;
import ru.itmo.soa.movie.service.MovieService;
import ru.itmo.soa.movie.service.exception.InvalidMovieDataException;
import ru.itmo.soa.movie.service.exception.InvalidSearchFilterException;
import ru.itmo.soa.movie.service.exception.MovieNotFoundException;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import javax.validation.Validator;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Endpoint
@Component
@Slf4j
public class MovieSoapEndpoint {
    public static final String NAMESPACE = "urn:ru.itmo.soa.movie";

    private final MovieService service;
    private final MovieApiMapper mapper;
    private final ObjectMapper objectMapper;
    private final Validator validator;

    public MovieSoapEndpoint(MovieService service, MovieApiMapper mapper, ObjectMapper objectMapper, Validator validator) {
        this.service = service;
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "addMovie")
    @ResponsePayload
    public Source addMovie(@RequestPayload Element request) {
        return execute(request, "addMovie", input -> {
            requireJson(input.contentType, input.accept, true);
            Movie created = service.addMovie(mapper.toDomain(read(input.body, MovieRequest.class)));
            return new SoapResponseDto(201, "/movies/" + created.getId(), mapper.toDto(created));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "searchMovies")
    @ResponsePayload
    public Source searchMovies(@RequestPayload Element request) {
        return execute(request, "searchMovies", input -> {
            requireJson(input.contentType, input.accept, true);
            MovieSearchRequest dto = read(input.body, MovieSearchRequest.class);
            return ok(mapper.toMoviePage(service.searchMovies(mapper.toDomain(dto))));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMovieById")
    @ResponsePayload
    public Source getMovieById(@RequestPayload Element request) {
        return execute(request, "getMovieById", input -> {
            requireJson(input.contentType, input.accept, false);
            return ok(mapper.toDto(service.getMovieById(movieId(input.pathParameter))));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "updateMovie")
    @ResponsePayload
    public Source updateMovie(@RequestPayload Element request) {
        return execute(request, "updateMovie", input -> {
            requireJson(input.contentType, input.accept, true);
            Movie updated = service.updateMovie(movieId(input.pathParameter),
                    mapper.toDomain(read(input.body, MovieRequest.class)));
            return ok(mapper.toDto(updated));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "deleteMovie")
    @ResponsePayload
    public Source deleteMovie(@RequestPayload Element request) {
        return execute(request, "deleteMovie", input -> {
            requireJson(input.contentType, input.accept, false);
            service.deleteMovie(movieId(input.pathParameter));
            return new SoapResponseDto(204, null, null);
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMovieWithMaxTagline")
    @ResponsePayload
    public Source getMovieWithMaxTagline(@RequestPayload Element request) {
        return execute(request, "getMovieWithMaxTagline", input -> {
            requireJson(input.contentType, input.accept, false);
            return ok(mapper.toDto(service.getMovieWithMaxTagline()));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMoviesByDirectorGreaterThan")
    @ResponsePayload
    public Source getMoviesByDirectorGreaterThan(@RequestPayload Element request) {
        return execute(request, "getMoviesByDirectorGreaterThan", input -> {
            requireJson(input.contentType, input.accept, false);
            Map<String, Object> query = parseQuery(input.query);
            String director = stringParameter(query, "director");
            int page = integerParameter(query, "page", 0);
            int size = integerParameter(query, "size", 20);
            return ok(mapper.toMoviePage(service.getByDirectorGreaterThan(director, page, size)));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getUniqueGenres")
    @ResponsePayload
    public Source getUniqueGenres(@RequestPayload Element request) {
        return execute(request, "getUniqueGenres", input -> {
            requireJson(input.contentType, input.accept, false);
            Map<String, Object> query = parseQuery(input.query);
            return ok(mapper.toGenrePage(service.getUniqueGenres(
                    integerParameter(query, "page", 0), integerParameter(query, "size", 20))));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "humiliateDirectors")
    @ResponsePayload
    public Source humiliateDirectors(@RequestPayload Element request) {
        return execute(request, "humiliateDirectors", input -> {
            requireJson(input.contentType, input.accept, true);
            DirectorsHumiliateRequest dto = read(input.body, DirectorsHumiliateRequest.class);
            List<DirectorsHumiliation> result = service.humiliateDirectors(dto.getDirectors());
            return ok(mapper.toDirectorsHumiliationResult(result));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "methodNotAllowed")
    @ResponsePayload
    public Source methodNotAllowed(@RequestPayload Element request) {
        return execute(request, "methodNotAllowed", input -> new SoapResponseDto(405, null,
                Map.of("status", 405, "message", "method not allowed")));
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "notFound")
    @ResponsePayload
    public Source notFound(@RequestPayload Element request) {
        return execute(request, "notFound", input -> new SoapResponseDto(404, null,
                Map.of("status", 404, "message", "not found")));
    }

    private Source execute(Element request, String operation, SoapOperation action) {
        SoapResponseDto response;
        try {
            response = action.invoke(readRequest(request));
        } catch (MovieNotFoundException e) {
            response = error(404, e.getMessage());
        } catch (InvalidMovieDataException e) {
            response = error(422, e.getMessage());
        } catch (ConstraintViolationException e) {
            int status = "addMovie".equals(operation) || "updateMovie".equals(operation) ? 422 : 400;
            response = error(status, e.getConstraintViolations().stream().map(ConstraintViolation::getMessage)
                    .collect(java.util.stream.Collectors.joining("; ")));
        } catch (InvalidSearchFilterException | IllegalArgumentException e) {
            response = error(400, e.getMessage());
        } catch (Exception e) {
            log.error("Unhandled SOAP operation {}", operation, e);
            response = error(500, "internal server error");
        }
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            Document document = factory.newDocumentBuilder().newDocument();
            Element root = document.createElementNS(NAMESPACE, "mov:" + operation + "Response");
            root.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:mov", NAMESPACE);
            document.appendChild(root);
            append(document, root, "status", Integer.toString(response.status));
            append(document, root, "location", response.location == null ? "" : response.location);
            String json = response.body == null ? "" : objectMapper.writeValueAsString(response.body);
            Element body = append(document, root, "body", "");
            if (response.body != null) {
                Object responseDto = objectMapper.convertValue(response.body, Object.class);
                String payloadName = responsePayloadName(operation, responseDto);
                Element payload = append(document, body, payloadName, "");
                if (responseDto instanceof Map<?, ?>) {
                    Map<?, ?> fields = (Map<?, ?>) responseDto;
                    fields.forEach((key, value) -> appendValue(document, payload, String.valueOf(key), value));
                } else {
                    appendValue(document, payload, "value", responseDto);
                }
            }
            return new DOMSource(root);
        } catch (Exception e) {
            throw new IllegalStateException("Could not create SOAP response", e);
        }
    }

    private String responsePayloadName(String operation, Object dto) {
        if (dto instanceof Map<?, ?>) return "apiError";
        if ("addMovie".equals(operation) || "getMovieById".equals(operation)
                || "updateMovie".equals(operation) || "getMovieWithMaxTagline".equals(operation)) return "movie";
        if ("getUniqueGenres".equals(operation)) return "genrePage";
        if ("humiliateDirectors".equals(operation)) return "humiliationResult";
        return "moviePage";
    }

    private SoapRequestDto readRequest(Element request) {
        Element queryElement = child(request, "query");
        Element bodyElement = child(request, "body");
        Object queryValue = queryElement == null ? null : xmlValue(queryElement);
        String queryJson = queryValue == null || (queryValue instanceof String && ((String) queryValue).isBlank())
                ? "{}" : objectMapper.valueToTree(queryValue).toString();
        Object bodyValue = bodyElement == null || !bodyElement.hasChildNodes() ? null : xmlValue(bodyElement);
        String bodyJson = bodyValue == null || (bodyValue instanceof String && ((String) bodyValue).isBlank())
                ? "" : objectMapper.valueToTree(bodyValue).toString();
        return new SoapRequestDto(value(request, "pathParameter"), queryJson, bodyJson,
                value(request, "contentType"), value(request, "accept"));
    }

    private <T> T read(String body, Class<T> type) {
        try {
            T dto = objectMapper.readValue(body, type);
            Set<ConstraintViolation<T>> violations = validator.validate(dto);
            if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
            return dto;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("invalid JSON request body", e);
        }
    }

    private Map<String, Object> parseQuery(String query) {
        try {
            return objectMapper.readValue(query, new TypeReference<Map<String, Object>>() { });
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid query parameters", e);
        }
    }

    private void requireJson(String contentType, String accept, boolean hasBody) {
        if (accept != null && !accept.isBlank() && !accept.contains("*/*")
                && !accept.toLowerCase(java.util.Locale.ROOT).contains("application/json")) {
            throw new IllegalArgumentException("only application/json is supported");
        }
        if (hasBody && (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT)
                .startsWith("application/json"))) {
            throw new IllegalArgumentException("request body must use application/json");
        }
    }

    private int movieId(String value) {
        int id = Integer.parseInt(value);
        if (id < 1) throw new IllegalArgumentException("id must be greater than 0");
        return id;
    }

    private String stringParameter(Map<String, Object> query, String name) {
        Object value = query.get(name);
        if (value == null || value.toString().isBlank()) throw new IllegalArgumentException("required query parameter is missing: " + name);
        return value.toString();
    }

    private int integerParameter(Map<String, Object> query, String name, int defaultValue) {
        Object value = query.get(name);
        return value == null ? defaultValue : Integer.parseInt(value.toString());
    }

    private SoapResponseDto ok(Object body) { return new SoapResponseDto(200, null, body); }

    private SoapResponseDto error(int status, String message) {
        return new SoapResponseDto(status, null, Map.of("status", status, "message", message == null ? "" : message));
    }

    private String value(Element parent, String localName) {
        Element element = child(parent, localName);
        return element == null ? "" : element.getTextContent();
    }

    private Element child(Element parent, String localName) {
        var nodes = parent.getElementsByTagNameNS("*", localName);
        return nodes.getLength() == 0 ? null : (Element) nodes.item(0);
    }

    private Object xmlValue(Element element) {
        Map<String, Object> values = new java.util.LinkedHashMap<>();
        var nodes = element.getChildNodes();
        boolean hasElements = false;
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element) {
                Element child = (Element) nodes.item(i);
                hasElements = true;
                Object value = xmlValue(child);
                Object previous = values.get(child.getLocalName());
                if (previous == null) values.put(child.getLocalName(), value);
                else if (previous instanceof List<?>) {
                    java.util.ArrayList<Object> items = new java.util.ArrayList<>((List<?>) previous);
                    items.add(value);
                    values.put(child.getLocalName(), items);
                } else values.put(child.getLocalName(), new java.util.ArrayList<>(List.of(previous, value)));
            }
        }
        if (!hasElements) return element.getTextContent();
        // Mule's XML writer may wrap a mapped JSON object in <root>.
        if (values.size() == 1 && values.containsKey("root")) return values.get("root");
        return values;
    }

    private Element appendQualified(Document document, Element parent, String name, String content) {
        Element child = document.createElementNS(NAMESPACE, "mov:" + name);
        child.setTextContent(content);
        parent.appendChild(child);
        return child;
    }

    private Element append(Document document, Element parent, String name, String content) {
        Element child = document.createElement(name);
        child.setTextContent(content);
        parent.appendChild(child);
        return child;
    }

    private void appendValue(Document document, Element parent, String name, Object value) {
        if (value instanceof Map<?, ?>) {
            Element node = append(document, parent, name, "");
            ((Map<?, ?>) value).forEach((key, item) -> appendValue(document, node, String.valueOf(key), item));
        } else if (value instanceof Iterable<?>) {
            for (Object item : (Iterable<?>) value) appendValue(document, parent, name, item);
        } else {
            append(document, parent, name, value == null ? "" : String.valueOf(value));
        }
    }

    @FunctionalInterface
    private interface SoapOperation { SoapResponseDto invoke(SoapRequestDto request) throws Exception; }

    private static final class SoapRequestDto {
        final String pathParameter, query, body, contentType, accept;
        SoapRequestDto(String pathParameter, String query, String body, String contentType, String accept) {
            this.pathParameter = pathParameter; this.query = query; this.body = body;
            this.contentType = contentType; this.accept = accept;
        }
    }

    private static final class SoapResponseDto {
        final int status; final String location; final Object body;
        SoapResponseDto(int status, String location, Object body) {
            this.status = status; this.location = location; this.body = body;
        }
    }
}
