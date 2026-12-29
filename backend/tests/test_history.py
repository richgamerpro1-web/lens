import csv
import io

from conftest import LINKS, encode, index, photo, search


def rows(response):
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("text/csv")
    return list(csv.DictReader(io.StringIO(response.content.decode("utf-8-sig"))))


def test_history_records_and_deletes(filled):
    first = search(filled, encode(photo("chelsea"))).json()
    second = search(filled, encode(photo("astronaut"))).json()
    history = filled.get("/history").json()
    assert history["total"] == 2
    assert [i["search_id"] for i in history["items"]] == [second["search_id"], first["search_id"]]
    assert history["items"][1]["exact_count"] == 1

    assert filled.delete(f"/history/{first['search_id']}").status_code == 200
    assert filled.get("/history").json()["total"] == 1
    assert filled.get(f"/search/{first['search_id']}").status_code == 404
    assert filled.delete("/history").json() == {"deleted": 1}
    assert filled.get("/history").json()["total"] == 0


def test_opting_out_of_history(filled):
    body = search(filled, encode(photo("chelsea")), save_history="false").json()
    assert body["saved"] is False
    assert filled.get("/history").json()["total"] == 0
    assert filled.get("/stats").json()["saved_searches"] == 0
    # Paging and filters still work until the search expires.
    url = f"/search/{body['search_id']}"
    assert filled.get(url).json()["total"] == 1
    with filled.app.state.service.db.transaction() as tx:
        tx.execute("UPDATE searches SET created_at = '2020-01-01T00:00:00.000Z'")
    search(filled, encode(photo("coffee")))
    assert filled.get(url).status_code == 404


def test_stats(filled):
    search(filled, encode(photo("chelsea")))
    assert filled.get("/stats").json() == {
        "indexed_images": 3,
        "indexed_by_platform": {"threads": 1, "x": 1, "tiktok": 1, "bluesky": 0, "mastodon": 0},
        "saved_searches": 1,
        "matches_found": 1,
    }


def test_csv_of_a_search(filled):
    body = search(filled, encode(photo("chelsea")), similar_threshold="0").json()
    exported = rows(filled.get("/export/csv", params={"search_id": body["search_id"]}))
    assert len(exported) == 3
    assert exported[0]["match_type"] == "exact"
    assert exported[0]["source_url"] == LINKS["x"]
    assert float(exported[0]["score"]) == 1.0


def test_csv_of_the_collection_neutralises_formulas(client):
    index(client, encode(photo("coffee")), caption="=HYPERLINK(1)")
    index(client, encode(photo("rocket")), caption='kopi, "pagi"\nbaris dua')
    captions = {row["caption"] for row in rows(client.get("/export/csv"))}
    assert captions == {"'=HYPERLINK(1)", 'kopi, "pagi"\nbaris dua'}


def test_csv_of_an_empty_collection_has_a_header(client):
    assert client.get("/export/csv").content.decode("utf-8-sig").startswith("platform,source_url")


def test_data_survives_a_restart_and_vectors_can_be_rebuilt(make_client, tmp_path):
    client = make_client()
    index(client, encode(photo("chelsea")))
    image_id = client.get("/images").json()["items"][0]["id"]
    # Simulates a move to an empty vector database.
    client.app.state.service.vectors.delete([image_id])
    client.__exit__(None, None, None)
    client.__enter__()
    body = search(client, encode(photo("chelsea")), exact_max_distance="0").json()
    assert body["counts"]["exact"] == 1
    assert client.app.state.service.vectors.get(image_id) is not None
