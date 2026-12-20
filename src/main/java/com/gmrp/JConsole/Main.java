/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole;

import com.gmrp.JConsole.wrapper.Wrapper;
import com.gmrp.JConsole.wrapper.WrapperConfig;
import com.gmrp.JConsole.wrapper.WrapperFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CountDownLatch;

public class Main {
	private static final Logger LOGGER = LoggerFactory.getLogger(Main.class);

	static void main(String[] args) {
		WrapperConfig wrapperConfig = new WrapperConfig().fromEnv();
		Wrapper wrapper = WrapperFactory.create(wrapperConfig);
		CountDownLatch stopSignal = new CountDownLatch(1);
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			LOGGER.info("Stopping JConsole");
			try {
				wrapper.close();
			} finally {
				stopSignal.countDown();
			}
		}, "jconsole-shutdown"));
		wrapper.start();
		LOGGER.info("JConsole started; press Ctrl-C to stop");
		try {
			stopSignal.await();
		} catch (InterruptedException error) {
			Thread.currentThread().interrupt();
			wrapper.close();
		}
	}
}
