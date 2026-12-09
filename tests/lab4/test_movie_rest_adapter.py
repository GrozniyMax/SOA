import json
import os
import ssl
import unittest
import urllib.error
import urllib.parse
import urllib.request
import uuid


BASE_URL = os.environ.get("LAB4_BASE_URL", "").rstrip("/")
SKIP_MESSAGE = "Set LAB4_BASE_URL to a running Compose API, for example https://localhost:8443"


def call_api(path, method="GET", body=None, headers=None):
    data = None if body is None else json.dumps(body).encode("utf-8")
    request = urllib.request.Request(
        BASE_URL + path,
        data=data,
        method=method,
        headers={"Content-Type": "application/json", "Accept": "application/json", **(headers or {})},
    )
    try:
        response = urllib.request.urlopen(request, context=ssl._create_unverified_context(), timeout=20)
    except urllib.error.HTTPError as error:
        response = error
    raw_body = response.read().decode("utf-8")
    try:
        parsed_body = json.loads(raw_body) if raw_body else None
    except json.JSONDecodeError:
        parsed_body = raw_body
    return response.status, response.headers, parsed_body


@unittest.skipUnless(BASE_URL, SKIP_MESSAGE)
class MovieRestAdapterIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.marker = uuid.uuid4().hex
        self.director = "Lab4 Integration " + self.marker
        self.movie_path = "/movie-service/movies"
        self.movie = {
            "name": "Lab4 Movie " + self.marker,
            "coordinates": {"x": int(self.marker[:6], 16), "y": 17.25},
            "oscarsCount": 3,
            "totalBoxOffice": 123.5,
            "tagline": "ZZZ Lab4 " + self.marker,
            "genre": "ACTION",
            "director": {"name": self.director},
        }
        status, headers, body = call_api(self.movie_path, "POST", self.movie)
        self.assertEqual(status, 201, body)
        self.movie_id = body["id"]

    def tearDown(self):
        if getattr(self, "movie_id", None) is not None:
            call_api(f"{self.movie_path}/{self.movie_id}", "DELETE")

    def test_create_read_update_delete_and_missing_id(self):
        status, _, created = call_api(f"{self.movie_path}/{self.movie_id}")
        self.assertEqual(status, 200)
        self.assertEqual(created["name"], self.movie["name"])

        updated = dict(self.movie, name="Updated " + self.marker)
        status, _, result = call_api(f"{self.movie_path}/{self.movie_id}", "PUT", updated)
        self.assertEqual(status, 200)
        self.assertEqual(result["name"], updated["name"])

        status, _, _ = call_api(f"{self.movie_path}/{self.movie_id}", "DELETE")
        self.assertEqual(status, 204)
        self.movie_id = None
        status, _, _ = call_api(f"{self.movie_path}/{created['id']}")
        self.assertEqual(status, 404)

    def test_search_filters_sorting_and_pagination(self):
        status, _, page = call_api(
            self.movie_path + "/search",
            "POST",
            {"filters": [{"path": "name", "value": self.movie["name"]}], "sort": "name:asc", "page": 0, "size": 1},
        )
        self.assertEqual(status, 200)
        self.assertEqual(page["total"], 1)
        self.assertEqual(page["items"][0]["id"], self.movie_id)
        self.assertEqual(page["size"], 1)

    def test_genres_director_search_and_max_tagline(self):
        status, _, genres = call_api(self.movie_path + "/genres?page=0&size=100")
        self.assertEqual(status, 200)
        self.assertIn("ACTION", genres["items"])

        query = urllib.parse.urlencode({"director": "A", "page": 0, "size": 100})
        status, _, directors = call_api(self.movie_path + "/by-directors-greater-than?" + query)
        self.assertEqual(status, 200)
        self.assertIn(self.movie_id, [movie["id"] for movie in directors["items"]])

        status, _, maximum = call_api(self.movie_path + "/by-max-tagline")
        self.assertEqual(status, 200)
        self.assertTrue(maximum["tagline"])

    def test_oscar_calls_reach_movie_through_haproxy_and_mule(self):
        status, _, result = call_api("/oscar/directors/by-genre/ACTION/humiliate", "POST", {})
        self.assertEqual(status, 200, result)
        self.assertGreaterEqual(result["revokedOscars"], 3)
        status, _, movie = call_api(f"{self.movie_path}/{self.movie_id}")
        self.assertEqual(status, 200)
        self.assertIsNone(movie["oscarsCount"])

    def test_invalid_movie_and_unknown_movie_statuses_are_preserved(self):
        invalid_movie = dict(self.movie, name=" ")
        status, _, _ = call_api(self.movie_path, "POST", invalid_movie)
        self.assertEqual(status, 422)
        status, _, _ = call_api(self.movie_path + "/2147483647")
        self.assertEqual(status, 404)

    def test_content_negotiation_statuses_are_preserved(self):
        status, _, _ = call_api(
            self.movie_path, "POST", self.movie, headers={"Content-Type": "text/plain"}
        )
        self.assertEqual(status, 415)
        status, _, _ = call_api(
            f"{self.movie_path}/{self.movie_id}", headers={"Accept": "application/xml"}
        )
        self.assertEqual(status, 406)


if __name__ == "__main__":
    unittest.main()
