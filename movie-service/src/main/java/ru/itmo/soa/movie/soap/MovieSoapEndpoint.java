package ru.itmo.soa.movie.soap;

import org.springframework.stereotype.Component;
import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Endpoint
@Component
public class MovieSoapEndpoint {

    public static final String NAMESPACE = "urn:ru.itmo.soa.movie";

    private final MovieSoapDispatcher dispatcher;

    public MovieSoapEndpoint(MovieSoapDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "addMovie")
    @ResponsePayload
    public Source addMovie(@RequestPayload Element request) throws Exception {
        return respond(request, "addMovie");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "searchMovies")
    @ResponsePayload
    public Source searchMovies(@RequestPayload Element request) throws Exception {
        return respond(request, "searchMovies");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMovieById")
    @ResponsePayload
    public Source getMovieById(@RequestPayload Element request) throws Exception {
        return respond(request, "getMovieById");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "updateMovie")
    @ResponsePayload
    public Source updateMovie(@RequestPayload Element request) throws Exception {
        return respond(request, "updateMovie");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "deleteMovie")
    @ResponsePayload
    public Source deleteMovie(@RequestPayload Element request) throws Exception {
        return respond(request, "deleteMovie");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMovieWithMaxTagline")
    @ResponsePayload
    public Source getMovieWithMaxTagline(@RequestPayload Element request) throws Exception {
        return respond(request, "getMovieWithMaxTagline");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getMoviesByDirectorGreaterThan")
    @ResponsePayload
    public Source getMoviesByDirectorGreaterThan(@RequestPayload Element request) throws Exception {
        return respond(request, "getMoviesByDirectorGreaterThan");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "getUniqueGenres")
    @ResponsePayload
    public Source getUniqueGenres(@RequestPayload Element request) throws Exception {
        return respond(request, "getUniqueGenres");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "humiliateDirectors")
    @ResponsePayload
    public Source humiliateDirectors(@RequestPayload Element request) throws Exception {
        return respond(request, "humiliateDirectors");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "methodNotAllowed")
    @ResponsePayload
    public Source methodNotAllowed(@RequestPayload Element request) throws Exception {
        return respond(request, "methodNotAllowed");
    }

    @PayloadRoot(namespace = NAMESPACE, localPart = "notFound")
    @ResponsePayload
    public Source notFound(@RequestPayload Element request) throws Exception {
        return respond(request, "notFound");
    }

    private Source respond(Element request, String operation) throws Exception {
        String pathParameter = decode(value(request, "pathParameterBase64"));
        String query = decode(value(request, "queryBase64"));
        String body = decode(value(request, "bodyBase64"));
        String contentType = decode(value(request, "contentTypeBase64"));
        String accept = decode(value(request, "acceptBase64"));
        MovieSoapDispatcher.MovieSoapResponse response = dispatcher.invoke(
                operation, pathParameter, query, body, contentType, accept);

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder().newDocument();
        Element root = document.createElementNS(NAMESPACE, "mov:" + operation + "Response");
        root.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:mov", NAMESPACE);
        document.appendChild(root);
        append(document, root, "status", Integer.toString(response.getStatus()));
        append(document, root, "location", response.getLocation() == null ? "" : response.getLocation());
        append(document, root, "bodyBase64", Base64.getEncoder().encodeToString(
                response.getBody().getBytes(StandardCharsets.UTF_8)));
        return new DOMSource(root);
    }

    private String value(Element parent, String localName) {
        var nodes = parent.getElementsByTagNameNS("*", localName);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent();
    }

    private String decode(String encoded) {
        return new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
    }

    private Element append(Document document, Element parent, String name, String content) {
        Element child = document.createElementNS(NAMESPACE, "mov:" + name);
        child.setTextContent(content);
        parent.appendChild(child);
        return child;
    }
}
