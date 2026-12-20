/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.client.http.dto.HttpMap;
import com.gmrp.JConsole.client.http.dto.HttpMapUserState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class HttpMapUserStateTest {

	private final ObjectMapper objectMapper = new ObjectMapper();

	@Test
	void shouldDeserializeStringLivery() throws Exception {
		String json = "{\"ge\":1,\"ac\":0,\"op\":1,\"as\":8,\"lv\":\"3\"}";
		HttpMapUserState state = objectMapper.readValue(json, HttpMapUserState.class);

		assertNotNull(state);
		assertEquals(Boolean.TRUE, state.ge());
		assertEquals(Boolean.FALSE, state.ac());
		assertEquals(Boolean.TRUE, state.op());
		assertEquals(8, state.as());
		assertNotNull(state.lv());
		assertNull(state.lv().ac_path());
		assertEquals(3, state.lv().idx());
	}

	@Test
	void shouldDeserializeMissingLivery() throws Exception {
		String json = "{\"ge\":1,\"ac\":0,\"op\":1,\"as\":0}";
		HttpMapUserState state = objectMapper.readValue(json, HttpMapUserState.class);

		assertNotNull(state);
		assertEquals(Boolean.TRUE, state.ge());
		assertEquals(Boolean.FALSE, state.ac());
		assertEquals(Boolean.TRUE, state.op());
		assertEquals(0, state.as());
		assertNull(state.lv());
	}

	@Test
	void shouldDeserializeObjectLivery() throws Exception {
		String json = "{\"ge\":1,\"as\":120,\"lv\":{\"ac_path\":\"a350\",\"idx\":10071,\"url\":\"https://example.test/airline.json\"}}";
		HttpMapUserState state = objectMapper.readValue(json, HttpMapUserState.class);

		assertNotNull(state);
		assertEquals(Boolean.TRUE, state.ge());
		assertEquals(120, state.as());
		assertNotNull(state.lv());
		assertEquals("a350", state.lv().ac_path());
		assertEquals("a350", state.lv().acPath());
		assertEquals(10071, state.lv().idx());
		assertEquals("https://example.test/airline.json", state.lv().url());
	}

	@Test
	void shouldDeserializeIntegerLivery() throws Exception {
		String json = "{\"ge\":0,\"as\":250,\"lv\":10071}";
		HttpMapUserState state = objectMapper.readValue(json, HttpMapUserState.class);

		assertNotNull(state);
		assertEquals(Boolean.FALSE, state.ge());
		assertEquals(250, state.as());
		assertNotNull(state.lv());
		assertNull(state.lv().ac_path());
		assertEquals(10071, state.lv().idx());
	}

	@Test
	void shouldDeserializeNullLivery() throws Exception {
		String json = "{\"ge\":0,\"as\":0,\"lv\":null}";
		HttpMapUserState state = objectMapper.readValue(json, HttpMapUserState.class);

		assertNotNull(state);
		assertNull(state.lv());
	}

	@Test
	void shouldDeserializeBooleanAircraftFlags() throws Exception {
		HttpMapUserState state = objectMapper.readValue(
				"{\"ge\":true,\"ac\":false,\"op\":true,\"as\":120}", HttpMapUserState.class);

		assertEquals(Boolean.TRUE, state.ge());
		assertEquals(Boolean.FALSE, state.ac());
		assertEquals(Boolean.TRUE, state.op());
	}

	@Test
	void shouldTreatInvalidAircraftFlagsAsUnknown() throws Exception {
		HttpMapUserState state = objectMapper.readValue(
				"{\"ge\":2,\"ac\":\"unknown\",\"op\":null}", HttpMapUserState.class);

		assertNull(state.ge());
		assertNull(state.ac());
		assertNull(state.op());
	}

	@Test
	void shouldPreserveOutOfRangeAirspeedAsUnknown() throws Exception {
		HttpMapUserState state = objectMapper.readValue("{\"ge\":0,\"as\":8024386379}", HttpMapUserState.class);

		assertNull(state.as());
	}

	@Test
	void shouldPreserveStringIdsAndTreatInvalidOptionalNumbersAsUnknown() throws Exception {
		String json = """
				{"userCount":1,"futureField":true,"users":[{
				  "id":"player-with-text-id",
				  "acid":null,
				  "ac":"",
				  "cs":"TEST",
				  "ad":true,
				  "st":{"gr":1,"ge":null,"as":8024386379,"futureState":1},
				  "ti":null,
				  "co":[],
				  "ve":[]
				}]}
				""";

		HttpMap map = objectMapper.readValue(json, HttpMap.class);

		assertEquals("player-with-text-id", map.users().getFirst().id());
		assertNull(map.users().getFirst().acid());
		assertNull(map.users().getFirst().ac());
		assertEquals(Boolean.TRUE, map.users().getFirst().ad());
		assertNull(map.users().getFirst().st().ge());
		assertNull(map.users().getFirst().st().as());
		assertNull(map.users().getFirst().ti());
	}

	@Test
	void shouldDeserializeFullMapResponse() throws Exception {
		String json = """
				{
				  "userCount": 3,
				  "users": [
				    {
				      "id": "123",
				      "acid": 456,
				      "ac": 1,
				      "cs": "TEST1",
				      "st": {"ge": 1, "ac": 0, "op": 1, "as": 8, "lv": "3"},
				      "co": [48.8566, 2.3522, 100.0, 0.0, 0.0, 90.0],
				      "ve": [10.0, 0.0, 0.0, 0.0, 0.0, 0.0],
				      "ti": 1700000000.0
				    },
				    {
				      "id": "124",
				      "acid": 457,
				      "ac": 2,
				      "cs": "TEST2",
				      "st": {"ge": 0, "ac": 1, "op": 0, "as": 0},
				      "co": [40.7128, -74.0060, 500.0, 0.0, 0.0, 180.0],
				      "ve": [0.0, 0.0, 0.0, 0.0, 0.0, 0.0],
				      "ti": 1700000001.0
				    },
				    {
				      "id": "125",
				      "acid": 458,
				      "ac": 0,
				      "cs": "TEST3",
				      "st": {"ge": 1, "ac": 0, "op": 1, "as": 250, "lv": {"ac_path": "a350", "idx": 10071}},
				      "co": [51.5074, -0.1278, 30000.0, 0.0, 0.0, 270.0],
				      "ve": [250.0, 0.0, 0.0, 0.0, 0.0, 0.0],
				      "ti": 1700000002.0
				    }
				  ]
				}
				""";

		HttpMap response = objectMapper.readValue(json, HttpMap.class);
		assertNotNull(response);
		assertEquals(3, response.users().size());
		assertEquals(Boolean.TRUE, response.users().get(0).st().ge());
		assertEquals(Boolean.FALSE, response.users().get(0).st().ac());
		assertEquals(Boolean.TRUE, response.users().get(0).st().op());
		assertEquals(3, response.users().get(0).st().lv().idx());
		assertNull(response.users().get(1).st().lv());
		assertEquals("a350", response.users().get(2).st().lv().ac_path());
		assertEquals(10071, response.users().get(2).st().lv().idx());
		assertEquals(Boolean.TRUE, response.users().get(2).st().ge());
	}
}
