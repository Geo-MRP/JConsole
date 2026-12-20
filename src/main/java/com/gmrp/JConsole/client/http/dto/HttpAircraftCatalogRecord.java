/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Metadata fields read from GeoFS's aircraft loader response. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record HttpAircraftCatalogRecord(Integer id, String name) {
}
