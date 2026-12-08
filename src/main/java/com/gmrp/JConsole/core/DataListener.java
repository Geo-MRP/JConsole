/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.core;

@FunctionalInterface
public interface DataListener {
	void onData(DataEnvelope data);
}
