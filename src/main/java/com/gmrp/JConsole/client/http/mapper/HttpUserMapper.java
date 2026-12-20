/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.mapper;

import com.gmrp.JConsole.client.http.dto.HttpMapUser;
import com.gmrp.JConsole.client.http.dto.HttpMapUserState;
import com.gmrp.JConsole.model.Aircraft;
import com.gmrp.JConsole.model.AircraftState;
import com.gmrp.JConsole.model.AngularVelocity;
import com.gmrp.JConsole.model.Coordinates;
import com.gmrp.JConsole.model.GeoPose;
import com.gmrp.JConsole.model.LinearVelocity;
import com.gmrp.JConsole.model.Livery;
import com.gmrp.JConsole.model.Orientation;
import com.gmrp.JConsole.model.Position;
import com.gmrp.JConsole.model.Twist;
import com.gmrp.JConsole.model.User;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.List;

public class HttpUserMapper {

	private HttpUserMapper() {
	}

	public static User toDomain(HttpMapUser dto) {
		if (dto == null) {
			return null;
		}

		GeoPose geoPose = mapGeoPose(dto.co());
		Twist twist = mapTwist(dto.ve());

		Integer airspeed = dto.st() == null ? null : dto.st().as();

		Livery livery = mapLivery(dto.st());
		AircraftState aircraftState = mapAircraftState(dto.st());
		Aircraft aircraft = new Aircraft(dto.ac(), null, livery, aircraftState);

		Instant timestamp = mapTimestamp(dto.ti());

		return new User(
				dto.id(),
				dto.acid(),
				dto.cs(),
				dto.ad(),
				geoPose,
				twist,
				airspeed,
				aircraft,
				timestamp);
	}

	private static Instant mapTimestamp(BigDecimal epochSeconds) {
		if (epochSeconds == null) {
			return null;
		}
		try {
			BigDecimal wholeSeconds = epochSeconds.setScale(0, RoundingMode.DOWN);
			long seconds = wholeSeconds.longValueExact();
			long nanoseconds = epochSeconds.subtract(wholeSeconds).movePointRight(9).longValue();
			return Instant.ofEpochSecond(seconds, nanoseconds);
		} catch (ArithmeticException | DateTimeException exception) {
			return null;
		}
	}

	private static Livery mapLivery(HttpMapUserState state) {
		if (state == null || state.lv() == null) {
			return null;
		}
		return new Livery(state.lv().ac_path(), state.lv().idx(), state.lv().url());
	}

	private static AircraftState mapAircraftState(HttpMapUserState state) {
		if (state == null) {
			return new AircraftState(null, null, null);
		}
		return new AircraftState(state.ge(), state.ac(), state.op());
	}

	private static GeoPose mapGeoPose(List<Double> co) {
		if (!hasValidVector(co)) {
			return null;
		}
		// co: [lat, lon, alt, roll, pitch, yaw]
		Coordinates coordinates = new Coordinates(co.get(0), co.get(1));
		Position position = new Position(coordinates, co.get(2));
		Orientation orientation = new Orientation(co.get(3), co.get(4), co.get(5));
		return new GeoPose(position, orientation);
	}

	private static Twist mapTwist(List<Double> ve) {
		if (!hasValidVector(ve)) {
			return null;
		}
		// ve: [linearX, linearY, linearZ, angularX, angularY, angularZ]
		LinearVelocity linearVelocity = new LinearVelocity(ve.get(0), ve.get(1), ve.get(2));
		AngularVelocity angularVelocity = new AngularVelocity(ve.get(3), ve.get(4), ve.get(5));
		return new Twist(linearVelocity, angularVelocity);
	}

	private static boolean hasValidVector(List<Double> values) {
		if (values == null || values.size() < 6) {
			return false;
		}
		for (int index = 0; index < 6; index++) {
			Double value = values.get(index);
			if (value == null || !Double.isFinite(value)) {
				return false;
			}
		}
		return true;
	}
}
