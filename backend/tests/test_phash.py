from app.phash import PHashIndex, hamming


def test_index_add_remove_and_search():
    index = PHashIndex()
    values = {f"id{i}": (i * 0x9E3779B97F4A7C15) % 2**64 for i in range(3000)}
    for image_id, value in values.items():
        index.add(image_id, value)
    for i in range(0, 3000, 3):
        index.remove(f"id{i}")
        del values[f"id{i}"]
    index.remove("unknown")
    assert len(index) == len(values)

    query = values["id1000"] ^ 0b111
    expected = {i: hamming(query, v) for i, v in values.items() if hamming(query, v) <= 20}
    hits = index.search(query, 20)
    assert {hit.image_id: hit.distance for hit in hits} == expected
    assert hits[0].image_id == "id1000" and hits[0].distance == 3


def test_empty_index():
    assert PHashIndex().search(2**64 - 1, 64) == []
