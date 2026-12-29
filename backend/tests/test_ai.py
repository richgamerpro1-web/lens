"""Vision AIs that suggest keywords; their answers are simulated here."""

import base64
import io
import json

import httpx
import pytest
from conftest import encode, photo, search
from PIL import Image
from test_live import KEY, FakeMonid

from app.ai import AiProvider, _parse, providers_from_env

FIRST = AiProvider("Pertama", "https://satu.example/v1", "m1")
SECOND = AiProvider("Kedua", "https://dua.example/v1", "m2", "kunci-dua")
GOOD = '{"query": "kucing belang", "english": "tabby cat", "description": "Seekor kucing menatap kamera."}'


class FakeAi(FakeMonid):
    def __init__(self):
        super().__init__()
        self.asked = []
        self.replies = {"satu.example": GOOD, "dua.example": GOOD}

    def __call__(self, request):
        if request.url.host not in self.replies:
            return super().__call__(request)
        self.asked.append(request)
        reply = self.replies[request.url.host]
        if isinstance(reply, int):
            return httpx.Response(reply, json={})
        if isinstance(reply, Exception):
            raise reply
        return httpx.Response(200, json={"choices": [{"message": {"content": reply}}]})


@pytest.fixture
def outside(monkeypatch):
    monkeypatch.setattr("app.live.time.sleep", lambda _: None)
    return FakeAi()


@pytest.fixture
def client(make_client, outside):
    return make_client(outside, ai_providers=(FIRST, SECOND), **KEY)


def test_ai_keywords_start_a_live_search(client, outside):
    body = search(client, encode(photo("chelsea")), ai_assist="true").json()
    assert body["ai"] == {
        "provider": "Pertama",
        "description": "Seekor kucing menatap kamera.",
        "keywords": "kucing belang",
        "keywords_en": "tabby cat",
        "error": None,
    }
    assert {str(r["input"]).count("kucing belang")
            for r in outside.runs if r["endpoint"] != "/free/fetch"} == {1}
    assert body["counts"]["exact"] == 1
    assert len(outside.asked) == 1
    again = client.get(f"/search/{body['search_id']}").json()
    assert again["ai"] == body["ai"]


def test_the_ai_gets_a_small_picture_without_metadata(client, outside):
    exif = Image.Exif()
    exif[0x010F] = "SecretCameraMaker"
    large = photo("chelsea").resize((1353, 900))
    search(client, encode(large, exif=exif), ai_assist="true")
    content = json.loads(outside.asked[0].content)["messages"][0]["content"]
    data = base64.b64decode(content[1]["image_url"]["url"].split(",")[1])
    assert b"SecretCameraMaker" not in data
    assert max(Image.open(io.BytesIO(data)).size) == 512


@pytest.mark.parametrize(
    "failure", [429, 500, "maaf, tidak bisa", '{"query": ""}', "{rusak}", httpx.ReadTimeout("x")]
)
def test_the_next_ai_takes_over(client, outside, failure):
    outside.replies["satu.example"] = failure
    body = search(client, encode(photo("chelsea")), ai_assist="true").json()
    assert body["ai"]["provider"] == "Kedua"
    assert outside.asked[1].headers["authorization"] == "Bearer kunci-dua"


def test_when_every_ai_fails_the_collection_is_still_searched(client, outside):
    outside.replies = dict.fromkeys(outside.replies, 503)
    response = search(client, encode(photo("chelsea")), ai_assist="true")
    assert response.status_code == 200
    assert "manual" in response.json()["ai"]["error"]
    assert outside.runs == []


def test_the_image_is_only_sent_when_asked_for(client, outside):
    image = encode(photo("chelsea"))
    search(client, image)
    search(client, image, keywords="kucing", ai_assist="true")
    assert outside.asked == []


def test_free_platforms_are_searched_in_both_languages(make_client, outside):
    client = make_client(outside, ai_providers=(FIRST,))
    search(client, encode(photo("chelsea")), ai_assist="true")
    assert {"kucing belang", "tabby cat", "kucingbelang", "tabbycat"} <= set(outside.free)
    assert outside.runs == [], "nothing is paid for without a key"


def test_answers_are_reduced_to_plain_words():
    assert _parse("a", f"Pikiran {{x}}\n```json\n{GOOD}\n```").keywords == "kucing belang"
    hostile = '{"query": "from:akun OR (kucing) https://jahat.example", "description": 5}'
    insight = _parse("a", hostile)
    assert insight.keywords == "from akun OR kucing" and insight.keywords_en is None
    assert insight.description == "5"
    assert _parse("a", "tanpa json") is None


def test_providers_follow_the_environment():
    assert [p.name for p in providers_from_env({})] == ["OVHcloud"]
    everything = {
        "GROQ_API_KEY": "a", "OPENROUTER_API_KEY": "b", "GEMINI_API_KEY": "c",
        "CLOUDFLARE_API_TOKEN": "d", "CLOUDFLARE_ACCOUNT_ID": "e", "GEMINI_MODEL": "lain",
    }
    found = providers_from_env(everything)
    assert [p.name for p in found] == [
        "OVHcloud", "Groq", "Cloudflare Workers AI", "OpenRouter", "Google Gemini"]
    assert found[-1].model == "lain"
    assert "d" not in [p.api_key for p in providers_from_env({"CLOUDFLARE_API_TOKEN": "d"})]
    assert providers_from_env({"SOCIAL_LENS_AI": "off"} | everything) == ()
    assert "'a'" not in repr(found)
