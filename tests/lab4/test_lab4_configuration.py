import unittest
from pathlib import Path
from xml.etree import ElementTree


ROOT = Path(__file__).resolve().parents[2]
SOAP_NAMESPACE = "urn:ru.itmo.soa.movie"
WSDL_NAMESPACES = {
    "wsdl": "http://schemas.xmlsoap.org/wsdl/",
    "xsd": "http://www.w3.org/2001/XMLSchema",
}
REST_OPERATIONS = {
    "addMovie",
    "searchMovies",
    "getMovieById",
    "updateMovie",
    "deleteMovie",
    "getMovieWithMaxTagline",
    "getMoviesByDirectorGreaterThan",
    "getUniqueGenres",
    "humiliateDirectors",
}


class Lab4ConfigurationTests(unittest.TestCase):
    def test_soap_contract_covers_the_movie_rest_operations(self):
        wsdl = ElementTree.parse(ROOT / "movie-service/src/main/resources/wsdl/movie.wsdl")
        operations = {
            operation.attrib["name"]
            for operation in wsdl.findall(".//wsdl:portType/wsdl:operation", WSDL_NAMESPACES)
        }
        self.assertTrue(REST_OPERATIONS.issubset(operations))

        schema = wsdl.find(".//xsd:schema", WSDL_NAMESPACES)
        self.assertIsNotNone(schema)
        self.assertIsNotNone(schema.find(f"xsd:element[@name='addMovie']", WSDL_NAMESPACES))
        self.assertIsNotNone(schema.find(f"xsd:element[@name='searchMovies']", WSDL_NAMESPACES))
        self.assertIsNotNone(schema.find(f"xsd:element[@name='humiliateDirectors']", WSDL_NAMESPACES))
        for field in ("contentType", "accept", "pathParameter", "query", "body"):
            self.assertIsNotNone(schema.find(f".//xsd:element[@name='{field}']", WSDL_NAMESPACES))
        response_type = schema.find("xsd:complexType[@name='MovieResponse']", WSDL_NAMESPACES)
        self.assertIsNotNone(response_type.find("xsd:sequence/xsd:element[@name='body']", WSDL_NAMESPACES))
        self.assertNotIn("Base64", "".join(schema.itertext()))
        self.assertEqual([], schema.findall(".//xsd:any", WSDL_NAMESPACES))
        for model in ("Coordinates", "Person", "MovieRequestData", "MovieSearchData", "MovieDto", "MoviePage", "GenrePage", "DirectorsData", "ApiError"):
            self.assertIsNotNone(schema.find(f"xsd:complexType[@name='{model}']", WSDL_NAMESPACES))
        self.assertIn(SOAP_NAMESPACE, wsdl.getroot().attrib["targetNamespace"])

    def test_soap_endpoint_and_mule_use_the_same_operation_names(self):
        endpoint = (ROOT / "movie-service/src/main/java/ru/itmo/soa/movie/soap/MovieSoapEndpoint.java").read_text()
        mule_config = (ROOT / "mule-esb/src/main/mule/mule.xml").read_text()
        for operation in REST_OPERATIONS:
            self.assertIn(f'localPart = "{operation}"', endpoint)
            self.assertIn(f"'{operation}'", mule_config)

        self.assertIn("spring-boot-starter-web-services", (ROOT / "movie-service/build.gradle.kts").read_text())

    def test_mule_discovers_movie_over_consul_and_logs_rest_calls(self):
        mule_config = (ROOT / "mule-esb/src/main/mule/mule.xml").read_text()
        self.assertIn("/v1/health/service/movie-service", mule_config)
        self.assertIn("write(read(vars.requestBody, 'application/json'), 'application/xml')", mule_config)
        self.assertNotIn("toBase64(vars.requestBody", mule_config)
        self.assertIn("vars.movieSoapUrl", mule_config)
        self.assertIn("/movie-service/ws", mule_config)
        self.assertIn("REST-to-SOAP", mule_config)
        self.assertIn("Oscar REST-to-SOAP", mule_config)

    def test_haproxy_keeps_oscar_api_and_sends_its_movie_calls_to_mule(self):
        haproxy = (ROOT / "deploy/haproxy/haproxy.cfg").read_text()
        self.assertRegex(haproxy, r"acl mule_path path_beg /oscar/movies/")
        self.assertIn("use_backend mule_esb if mule_path", haproxy)
        self.assertIn("default_backend oscars", haproxy)
        self.assertIn("_mule-esb._tcp.service.consul", haproxy)
        self.assertIn("_oscar-service._tcp.service.consul", haproxy)

    def test_compose_scales_and_logs_mule_for_gateway_and_oscar(self):
        compose = (ROOT / "deploy/docker-compose.yml").read_text()
        gateway_config = (ROOT / "deploy/consul/config/api-gateway.yml").read_text()
        self.assertRegex(compose, r"mule:\s+deploy:\s+replicas: \$\{MULE_REPLICAS:-2\}")
        self.assertIn("./logs/mule:/logs", compose)
        self.assertIn("MULE_BACKEND_SLOTS", compose)
        self.assertRegex(gateway_config, r"movie-service:[\s\S]*?url: \$\{MOVIE_REST_URL:http://haproxy:9090\}")
        self.assertIn('name = "mule-esb"',
                      (ROOT / "oscar-service/src/main/java/ru/itmo/soa/oscar/client/MovieServiceFeignClient.java").read_text())


if __name__ == "__main__":
    unittest.main()
