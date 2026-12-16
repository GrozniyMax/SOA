package ru.itmo.soa.movie.soap;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import ru.itmo.soa.movie.controller.mapper.MovieApiMapper;
import ru.itmo.soa.movie.domain.Movie;
import ru.itmo.soa.movie.domain.MovieSearchCriteria;
import ru.itmo.soa.movie.dto.DirectorsHumiliateRequest;
import ru.itmo.soa.movie.dto.MovieRequest;
import ru.itmo.soa.movie.dto.MovieSearchRequest;
import ru.itmo.soa.movie.service.MovieService;
import ru.itmo.soa.movie.service.exception.InvalidMovieDataException;
import ru.itmo.soa.movie.service.exception.InvalidSearchFilterException;
import ru.itmo.soa.movie.service.exception.MovieNotFoundException;
import ru.itmo.soa.movie.soap.dto.*;

import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import javax.validation.Validator;
import javax.xml.bind.JAXBElement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

@Endpoint
@Component
@Slf4j
public class MovieSoapEndpoint {
    public static final String NAMESPACE = "urn:ru.itmo.soa.movie";

    private final MovieService service;
    private final MovieApiMapper mapper;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final ObjectFactory xml = new ObjectFactory();

    public MovieSoapEndpoint(MovieService service, MovieApiMapper mapper, ObjectMapper objectMapper, Validator validator) {
        this.service = service;
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.validator = validator;
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "addMovie")
    @ResponsePayload
    public JAXBElement<MovieResponse> addMovie(@RequestPayload JAXBElement<MovieOperationRequest> request) {
        MovieOperationRequest input = request.getValue();
        return execute("addMovie", () -> {
            requireJson(input.getContentType(), input.getAccept(), true);
            MovieRequest dto = movieRequest(input.getBody().getRoot());
            validate(dto);
            Movie created = service.addMovie(mapper.toDomain(dto));
            return result(201, "/movies/" + created.getId(), mapper.toDto(created));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "searchMovies")
    @ResponsePayload
    public JAXBElement<MovieResponse> searchMovies(@RequestPayload JAXBElement<SearchOperationRequest> request) {
        SearchOperationRequest input = request.getValue();
        return execute("searchMovies", () -> {
            requireJson(input.getContentType(), input.getAccept(), true);
            MovieSearchRequest dto = searchRequest(input.getBody().getRoot());
            validate(dto);
            MovieSearchCriteria criteria = mapper.toDomain(dto);
            return result(200, null, mapper.toMoviePage(service.searchMovies(criteria)));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMovieById")
    @ResponsePayload
    public JAXBElement<MovieResponse> getMovieById(@RequestPayload JAXBElement<OperationRequest> request) {
        OperationRequest input = request.getValue();
        return execute("getMovieById", () -> {
            requireJson(input.getContentType(), input.getAccept(), false);
            return result(200, null, mapper.toDto(service.getMovieById(movieId(input.getPathParameter()))));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "updateMovie")
    @ResponsePayload
    public JAXBElement<MovieResponse> updateMovie(@RequestPayload JAXBElement<MovieOperationRequest> request) {
        MovieOperationRequest input = request.getValue();
        return execute("updateMovie", () -> {
            requireJson(input.getContentType(), input.getAccept(), true);
            MovieRequest dto = movieRequest(input.getBody().getRoot());
            validate(dto);
            Movie updated = service.updateMovie(movieId(input.getPathParameter()), mapper.toDomain(dto));
            return result(200, null, mapper.toDto(updated));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "deleteMovie")
    @ResponsePayload
    public JAXBElement<MovieResponse> deleteMovie(@RequestPayload JAXBElement<OperationRequest> request) {
        OperationRequest input = request.getValue();
        return execute("deleteMovie", () -> {
            requireJson(input.getContentType(), input.getAccept(), false);
            service.deleteMovie(movieId(input.getPathParameter()));
            return result(204, null, null);
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMovieWithMaxTagline")
    @ResponsePayload
    public JAXBElement<MovieResponse> getMovieWithMaxTagline(@RequestPayload JAXBElement<OperationRequest> request) {
        OperationRequest input = request.getValue();
        return execute("getMovieWithMaxTagline", () -> {
            requireJson(input.getContentType(), input.getAccept(), false);
            return result(200, null, mapper.toDto(service.getMovieWithMaxTagline()));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMoviesByDirectorGreaterThan")
    @ResponsePayload
    public JAXBElement<MovieResponse> getMoviesByDirectorGreaterThan(@RequestPayload JAXBElement<OperationRequest> request) {
        OperationRequest input = request.getValue();
        return execute("getMoviesByDirectorGreaterThan", () -> {
            requireJson(input.getContentType(), input.getAccept(), false);
            QueryParams q = query(input.getQuery());
            if (q.getDirector() == null || q.getDirector().isBlank()) throw new IllegalArgumentException("required query parameter is missing: director");
            return result(200, null, mapper.toMoviePage(service.getByDirectorGreaterThan(
                    q.getDirector(), q.getPage() == null ? 0 : q.getPage(), q.getSize() == null ? 20 : q.getSize())));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getUniqueGenres")
    @ResponsePayload
    public JAXBElement<MovieResponse> getUniqueGenres(@RequestPayload JAXBElement<OperationRequest> request) {
        OperationRequest input = request.getValue();
        return execute("getUniqueGenres", () -> {
            requireJson(input.getContentType(), input.getAccept(), false);
            QueryParams q = query(input.getQuery());
            return result(200, null, mapper.toGenrePage(service.getUniqueGenres(
                    q.getPage() == null ? 0 : q.getPage(), q.getSize() == null ? 20 : q.getSize())));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "humiliateDirectors")
    @ResponsePayload
    public JAXBElement<MovieResponse> humiliateDirectors(@RequestPayload JAXBElement<DirectorsOperationRequest> request) {
        DirectorsOperationRequest input = request.getValue();
        return execute("humiliateDirectors", () -> {
            requireJson(input.getContentType(), input.getAccept(), true);
            DirectorsHumiliateRequest dto = new DirectorsHumiliateRequest();
            dto.setDirectors(input.getBody().getRoot().getDirectors());
            validate(dto);
            return result(200, null, mapper.toDirectorsHumiliationResult(service.humiliateDirectors(dto.getDirectors())));
        });
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "methodNotAllowed")
    @ResponsePayload
    public JAXBElement<MovieResponse> methodNotAllowed(@RequestPayload JAXBElement<OperationRequest> request) {
        return execute("methodNotAllowed", () -> result(405, null, Map.of("status", 405, "message", "method not allowed")));
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "notFound")
    @ResponsePayload
    public JAXBElement<MovieResponse> notFound(@RequestPayload JAXBElement<OperationRequest> request) {
        return execute("notFound", () -> result(404, null, Map.of("status", 404, "message", "not found")));
    }

    private JAXBElement<MovieResponse> execute(String operation, Supplier<SoapResult> action) {
        SoapResult result;
        try {
            result = action.get();
        } catch (MovieNotFoundException e) {
            result = result(404, null, error(404, e.getMessage()));
        } catch (InvalidMovieDataException e) {
            result = result(422, null, error(422, e.getMessage()));
        } catch (ConstraintViolationException e) {
            int status = "addMovie".equals(operation) || "updateMovie".equals(operation) ? 422 : 400;
            result = result(status, null, error(status, e.getConstraintViolations().stream()
                    .map(ConstraintViolation::getMessage).collect(Collectors.joining("; "))));
        } catch (InvalidSearchFilterException | IllegalArgumentException e) {
            result = result(400, null, error(400, e.getMessage()));
        } catch (Exception e) {
            log.error("Unhandled SOAP operation {}", operation, e);
            result = result(500, null, error(500, "internal server error"));
        }
        MovieResponse response = xml.createMovieResponse();
        response.setStatus(result.status);
        response.setLocation(result.location);
        if (result.body != null) response.setBody(responseBody(operation, result.body));
        return responseElement(operation, response);
    }

    private MovieResponseBody responseBody(String operation, Object body) {
        MovieResponseBody result = xml.createMovieResponseBody();
        if (body instanceof Map<?, ?>) result.setApiError(convert(body, ApiError.class));
        else if ("addMovie".equals(operation) || "getMovieById".equals(operation) || "updateMovie".equals(operation)
                || "getMovieWithMaxTagline".equals(operation)) result.setMovie(movieDto((ru.itmo.soa.movie.dto.Movie) body));
        else if ("getUniqueGenres".equals(operation)) result.setGenrePage(genrePage((ru.itmo.soa.movie.dto.GenrePage) body));
        else if ("humiliateDirectors".equals(operation)) result.setHumiliationResult(humiliationResult((ru.itmo.soa.movie.dto.DirectorsHumiliationResult) body));
        else result.setMoviePage(moviePage((ru.itmo.soa.movie.dto.MoviePage) body));
        return result;
    }

    private JAXBElement<MovieResponse> responseElement(String operation, MovieResponse response) {
        switch (operation) {
            case "addMovie": return xml.createAddMovieResponse(response);
            case "searchMovies": return xml.createSearchMoviesResponse(response);
            case "getMovieById": return xml.createGetMovieByIdResponse(response);
            case "updateMovie": return xml.createUpdateMovieResponse(response);
            case "deleteMovie": return xml.createDeleteMovieResponse(response);
            case "getMovieWithMaxTagline": return xml.createGetMovieWithMaxTaglineResponse(response);
            case "getMoviesByDirectorGreaterThan": return xml.createGetMoviesByDirectorGreaterThanResponse(response);
            case "getUniqueGenres": return xml.createGetUniqueGenresResponse(response);
            case "humiliateDirectors": return xml.createHumiliateDirectorsResponse(response);
            case "methodNotAllowed": return xml.createMethodNotAllowedResponse(response);
            default: return xml.createNotFoundResponse(response);
        }
    }

    private MovieSearchRequest searchRequest(MovieSearchData source) {
        MovieSearchRequest result = new MovieSearchRequest();
        List<ru.itmo.soa.movie.dto.MovieFilter> filters = new ArrayList<>();
        for (JAXBElement<?> value : source.getFiltersOrSortOrPage()) {
            switch (value.getName().getLocalPart()) {
                case "filters": filters.add(movieFilter((MovieFilter) value.getValue())); break;
                case "sort": result.setSort(String.valueOf(value.getValue())); break;
                case "page": result.setPage(Integer.valueOf(value.getValue().toString())); break;
                case "size": result.setSize(Integer.valueOf(value.getValue().toString())); break;
                default: throw new IllegalArgumentException("unsupported search field");
            }
        }
        result.setFilters(filters);
        return result;
    }

    private QueryParams query(QueryEnvelope query) {
        return query == null || query.getRoot() == null ? xml.createQueryParams() : query.getRoot();
    }

    private <T> T convert(Object source, Class<T> target) {
        return objectMapper.convertValue(source, target);
    }

    private MovieRequest movieRequest(MovieRequestData source) {
        MovieRequest result = new MovieRequest();
        result.setName(source.getName());
        result.setCoordinates(new ru.itmo.soa.movie.dto.Coordinates(source.getCoordinates().getX(), source.getCoordinates().getY()));
        result.setOscarsCount(value(source.getOscarsCount()));
        result.setTotalBoxOffice(value(source.getTotalBoxOffice()));
        result.setTagline(value(source.getTagline()));
        result.setGenre(ru.itmo.soa.movie.dto.MovieGenre.fromValue(source.getGenre().value()));
        ru.itmo.soa.movie.dto.Person director = new ru.itmo.soa.movie.dto.Person();
        director.setName(source.getDirector().getName());
        JAXBElement<XMLGregorianCalendar> birthday = source.getDirector().getBirthday();
        if (birthday != null && birthday.getValue() != null) director.setBirthday(birthday.getValue().toGregorianCalendar().toZonedDateTime().toLocalDate());
        JAXBElement<EyeColor> eyeColor = source.getDirector().getEyeColor();
        if (eyeColor != null && eyeColor.getValue() != null) director.setEyeColor(ru.itmo.soa.movie.dto.EyeColor.fromValue(eyeColor.getValue().value()));
        JAXBElement<HairColor> hairColor = source.getDirector().getHairColor();
        if (hairColor != null && hairColor.getValue() != null) director.setHairColor(ru.itmo.soa.movie.dto.HairColor.fromValue(hairColor.getValue().value()));
        result.setDirector(director);
        return result;
    }

    private ru.itmo.soa.movie.dto.MovieFilter movieFilter(ru.itmo.soa.movie.soap.dto.MovieFilter source) {
        ru.itmo.soa.movie.dto.MovieFilter result = new ru.itmo.soa.movie.dto.MovieFilter();
        result.setPath(ru.itmo.soa.movie.dto.MovieFieldPath.fromValue(source.getPath().value()));
        result.setValue(source.getValue());
        if (source.getComparator() != null) result.setComparator(ru.itmo.soa.movie.dto.Comparator.fromValue(source.getComparator().value()));
        return result;
    }

    private MovieDto movieDto(ru.itmo.soa.movie.dto.Movie source) {
        MovieDto result = xml.createMovieDto();
        result.setId(source.getId()); result.setName(source.getName());
        ru.itmo.soa.movie.soap.dto.Coordinates coordinates = new ru.itmo.soa.movie.soap.dto.Coordinates();
        coordinates.setX(source.getCoordinates().getX()); coordinates.setY(source.getCoordinates().getY());
        result.setCoordinates(coordinates);
        result.setCreationDate(xmlDate(source.getCreationDate()));
        result.setOscarsCount(xml.createMovieDtoOscarsCount(source.getOscarsCount()));
        result.setTotalBoxOffice(xml.createMovieDtoTotalBoxOffice(source.getTotalBoxOffice()));
        result.setTagline(xml.createMovieDtoTagline(source.getTagline()));
        result.setGenre(Genre.fromValue(source.getGenre().getValue()));
        result.setDirector(personDto(source.getDirector()));
        return result;
    }

    private ru.itmo.soa.movie.soap.dto.Person personDto(ru.itmo.soa.movie.dto.Person source) {
        ru.itmo.soa.movie.soap.dto.Person result = xml.createPerson();
        result.setName(source.getName());
        if (source.getBirthday() != null) result.setBirthday(xml.createPersonBirthday(xmlDate(source.getBirthday())));
        if (source.getEyeColor() != null) result.setEyeColor(xml.createPersonEyeColor(EyeColor.fromValue(source.getEyeColor().getValue())));
        if (source.getHairColor() != null) result.setHairColor(xml.createPersonHairColor(HairColor.fromValue(source.getHairColor().getValue())));
        return result;
    }

    private MoviePage moviePage(ru.itmo.soa.movie.dto.MoviePage source) {
        MoviePage result = xml.createMoviePage();
        source.getItems().forEach(item -> result.getItems().add(movieDto(item)));
        result.setTotal(source.getTotal()); result.setPage(source.getPage()); result.setSize(source.getSize());
        return result;
    }

    private GenrePage genrePage(ru.itmo.soa.movie.dto.GenrePage source) {
        GenrePage result = xml.createGenrePage();
        source.getItems().forEach(item -> result.getItems().add(Genre.fromValue(item.getValue())));
        result.setTotal(source.getTotal()); result.setPage(source.getPage()); result.setSize(source.getSize());
        return result;
    }

    private HumiliationResult humiliationResult(ru.itmo.soa.movie.dto.DirectorsHumiliationResult source) {
        HumiliationResult result = xml.createHumiliationResult();
        source.getResults().forEach(item -> {
            Humiliation row = xml.createHumiliation(); row.setDirector(item.getDirector()); row.setRevokedOscars(item.getRevokedOscars());
            result.getResults().add(row);
        });
        return result;
    }

    private XMLGregorianCalendar xmlDate(java.time.LocalDate value) {
        if (value == null) return null;
        try { return DatatypeFactory.newInstance().newXMLGregorianCalendar(value.toString()); }
        catch (Exception e) { throw new IllegalStateException("cannot convert date to XML", e); }
    }

    private <T> T value(JAXBElement<T> element) { return element == null ? null : element.getValue(); }

    private <T> void validate(T dto) {
        var violations = validator.validate(dto);
        if (!violations.isEmpty()) throw new ConstraintViolationException(violations);
    }

    private void requireJson(String contentType, String accept, boolean hasBody) {
        if (accept != null && !accept.isBlank() && !accept.contains("*/*")
                && !accept.toLowerCase(java.util.Locale.ROOT).contains("application/json")) {
            throw new IllegalArgumentException("only application/json is supported");
        }
        if (hasBody && (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT)
                .startsWith("application/json"))) throw new IllegalArgumentException("request body must use application/json");
    }

    private int movieId(String value) {
        int id = Integer.parseInt(value);
        if (id < 1) throw new IllegalArgumentException("id must be greater than 0");
        return id;
    }

    private Map<String, Object> error(int status, String message) {
        return Map.of("status", status, "message", message == null ? "" : message);
    }

    private SoapResult result(int status, String location, Object body) { return new SoapResult(status, location, body); }

    private static final class SoapResult {
        final int status; final String location; final Object body;
        SoapResult(int status, String location, Object body) { this.status = status; this.location = location; this.body = body; }
    }
}
