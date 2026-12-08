/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.gmrp.JConsole.client.http.dto.HttpMapUser;
import com.gmrp.JConsole.client.http.dto.HttpMapUserStateLivery;
import com.gmrp.JConsole.client.http.dto.HttpMapUserState;
import com.gmrp.JConsole.client.http.mapper.HttpUserMapper;
import com.gmrp.JConsole.model.User;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class HttpUserMapperTest {

	@Test
	void shouldReturnNullWhenDtoIsNull() {
		assertNull(HttpUserMapper.toDomain(null));
	}

	@Test
	void shouldMapUserWithCustomAircraftLivery() {
		HttpMapUserStateLivery livery = new HttpMapUserStateLivery("a350", 10071);
		HttpMapUserState state = new HttpMapUserState(0, 240, livery);
		HttpMapUser dto = new HttpMapUser(
				"100",
				200,
				0,
				"AFR123",
				state,
				List.of(48.8566, 2.3522, 10000.0, 1.0, 2.0, 90.0),
				List.of(240.0, 0.0, 5.0, 0.1, 0.0, 0.2),
				BigDecimal.valueOf(1700000000.0));

		User user = HttpUserMapper.toDomain(dto);

		assertNotNull(user);
		assertEquals("100", user.id());
		assertEquals(200, user.accountId());
		assertEquals("AFR123", user.callsign());
		assertEquals(Boolean.FALSE, user.isGrounded());
		assertEquals(240, user.airspeed());
		assertEquals(Instant.ofEpochSecond(1700000000L), user.timestamp());

		assertNotNull(user.aircraft());
		assertEquals(0, user.aircraft().id());
		assertEquals("a350", user.aircraft().name());
		assertEquals(10071, user.aircraft().liveryIndex());

		assertNotNull(user.geoPose());
		assertEquals(48.8566, user.geoPose().position().coordinates().latitude());
		assertEquals(2.3522, user.geoPose().position().coordinates().longitude());
		assertEquals(10000.0, user.geoPose().position().altitude());
		assertEquals(1.0, user.geoPose().orientation().roll());
		assertEquals(2.0, user.geoPose().orientation().pitch());
		assertEquals(90.0, user.geoPose().orientation().yaw());

		assertNotNull(user.twist());
		assertEquals(240.0, user.twist().linearVelocity().x());
		assertEquals(0.0, user.twist().linearVelocity().y());
		assertEquals(5.0, user.twist().linearVelocity().z());
		assertEquals(0.1, user.twist().angularVelocity().rollRate());
		assertEquals(0.0, user.twist().angularVelocity().pitchRate());
		assertEquals(0.2, user.twist().angularVelocity().yawRate());
	}

	@Test
	void shouldMapUserWithNumericLivery() {
		HttpMapUserStateLivery livery = new HttpMapUserStateLivery(null, 3);
		HttpMapUserState state = new HttpMapUserState(1, 10, livery);
		HttpMapUser dto = new HttpMapUser(
				"101",
				201,
				1,
				"CES1",
				state,
				List.of(48.8566, 2.3522, 100.0, 0.0, 0.0, 0.0),
				List.of(10.0, 0.0, 0.0, 0.0, 0.0, 0.0),
				BigDecimal.valueOf(1700000000.0));

		User user = HttpUserMapper.toDomain(dto);

		assertNotNull(user);
		assertEquals(Boolean.TRUE, user.isGrounded());
		assertEquals(10, user.airspeed());
		assertEquals(1, user.aircraft().id());
		assertNull(user.aircraft().name());
		assertEquals(3, user.aircraft().liveryIndex());
	}

	@Test
	void shouldMapUserWithoutLivery() {
		HttpMapUserState state = new HttpMapUserState(1, 0, null);
		HttpMapUser dto = new HttpMapUser(
				"102",
				202,
				2,
				"CES2",
				state,
				List.of(48.8566, 2.3522, 100.0, 0.0, 0.0, 0.0),
				List.of(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
				BigDecimal.valueOf(1700000000.0));

		User user = HttpUserMapper.toDomain(dto);

		assertNotNull(user);
		assertEquals(Boolean.TRUE, user.isGrounded());
		assertEquals(0, user.airspeed());
		assertEquals(2, user.aircraft().id());
		assertNull(user.aircraft().name());
		assertNull(user.aircraft().liveryIndex());
	}

	@Test
	void shouldHandleNullStateAndLists() {
		HttpMapUser dto = new HttpMapUser(
				"abc",
				203,
				3,
				"CES3",
				null,
				null,
				null,
				BigDecimal.valueOf(1700000000.0));

		User user = HttpUserMapper.toDomain(dto);

		assertNotNull(user);
		assertEquals("abc", user.id());
		assertNull(user.isGrounded());
		assertNull(user.airspeed());
		assertNull(user.geoPose());
		assertNull(user.twist());
		assertEquals(3, user.aircraft().id());
		assertNull(user.aircraft().name());
	}

	@Test
	void shouldPreserveTimestampSubMillisecondsAndMissingIds() {
		HttpMapUser dto = new HttpMapUser(
				null,
				null,
				null,
				null,
				new HttpMapUserState(null, null, null),
				null,
				null,
				new BigDecimal("1700000000.123456789"));

		User user = HttpUserMapper.toDomain(dto);

		assertNull(user.id());
		assertNull(user.accountId());
		assertNull(user.aircraft().id());
		assertEquals(Instant.ofEpochSecond(1700000000L, 123456789), user.timestamp());
	}

	@Test
	void shouldTreatInvalidGroundedFlagsAndVectorsAsUnknown() {
		HttpMapUser dto = new HttpMapUser(
				"103",
				null,
				null,
				"CES4",
				new HttpMapUserState(2, null, null),
				java.util.Arrays.asList(48.0, 2.0, null, 0.0, 0.0, 0.0),
				List.of(10.0, 0.0, 0.0, 0.0, 0.0, 0.0),
				null);

		User user = HttpUserMapper.toDomain(dto);

		assertNull(user.isGrounded());
		assertNull(user.airspeed());
		assertNull(user.geoPose());
		assertNotNull(user.twist());
		assertNull(user.timestamp());
	}
}
