/*

This file is part of the MMBase Streams application,
which is part of MMBase - an open source content management system.
    Copyright (C) 2009 André van Toly, Michiel Meeuwissen

MMBase Streams is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

MMBase Streams is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with MMBase. If not, see <http://www.gnu.org/licenses/>.

*/

package org.mmbase.streams.thumbnails;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.mmbase.streams.createcaches.*;

import org.mmbase.bridge.*;
import org.mmbase.util.logging.*;
import org.mmbase.util.functions.*;

/**
 * Function that submits {@link FFMpegThumbNailCreator} to create an image.
 *
 * @author Michiel Meeuwissen
 * @version $Id$
 */

public class WaitFunction extends NodeFunction<Node> {

    private static final Logger LOG = Logging.getLoggerInstance(WaitFunction.class);

    private final static int TIMEOUT = 2;
    public final static Parameter[] PARAMETERS = {  };
    public WaitFunction() {
        super("wait", PARAMETERS);
    }


    static long wait(final Node thumb) {
        return wait(thumb, TIMEOUT);
    }

    /**
     * Thumbnails (by node number) for which a creator is queued or running. Requests for a thumbnail that is already
     * being created wait for that job, instead of submitting yet another ffmpeg call for the same image.
     */
    private static final ConcurrentMap<Integer, Future<Long>> RUNNING = new ConcurrentHashMap<Integer, Future<Long>>();

    /**
     * Thumbnails (by node number) for which ffmpeg did not produce an image. These are not retried (until restart, or
     * until {@link #forget(int)}), otherwise every view of a page with such a thumbnail would run ffmpeg again.
     */
    private static final Set<Integer> FAILED = ConcurrentHashMap.newKeySet();

    /**
     * Makes sure that a next request for the given thumbnail will try to create it again, e.g. because its time changed.
     */
    static void forget(int thumbNumber) {
        FAILED.remove(thumbNumber);
    }

    static boolean hasFailed(int thumbNumber) {
        return FAILED.contains(thumbNumber);
    }

    private static Future<Long> getOrSubmit(final Node thumb) {
        final int number = thumb.getNumber();
        Future<Long> existing = RUNNING.get(number);
        if (existing != null) {
            LOG.service("Thumbnail " + number + " is already being created");
            return existing;
        }
        final FFMpegThumbNailCreator creator = new FFMpegThumbNailCreator(thumb, thumb.getNodeManager().getField("handle"));
        final FutureTask<Long> task = new FutureTask<Long>(() -> {
            Long result = creator.call();
            if ((result == null || result < 1) && ! Thread.currentThread().isInterrupted()) {
                LOG.warn("Could not create thumbnail " + number + " (result " + result + "), will not try again");
                FAILED.add(number);
            }
            return result;
        }) {
            @Override
            protected void done() {
                RUNNING.remove(number, this);
            }
        };
        existing = RUNNING.putIfAbsent(number, task);
        if (existing != null) {
            // other thread was just before us
            return existing;
        }
        LOG.debug("Triggering a conversion");
        Executors.submit(Stage.RECOGNIZER, () -> {
            task.run();
            return null;
        });
        return task;
    }

    static long wait(final Node thumb, Integer timeout) {
        if (timeout < 0) timeout = TIMEOUT;
        if (thumb.isNull("handle")) {
            if (FAILED.contains(thumb.getNumber())) {
                LOG.debug("Creating thumbnail " + thumb.getNumber() + " failed before, not trying again");
                return 0;
            }
            Future<Long> future = getOrSubmit(thumb);
            try {
                LOG.service("And waiting " + timeout + " seconds for it");
                Long result = future.get(timeout, TimeUnit.SECONDS); // wait for result
                if (result == null) {
                    LOG.warn("ffmpeg thumb nail creator returned null (thumb " + thumb + "). No file found?");
                    return 0;
                }
                LOG.service("Found " + result + " bytes");
                return result;
            } catch (TimeoutException te) {
                LOG.service("Waited for thumb " + timeout + " seconds: " + te.getMessage());
                return 0;
            } catch (InterruptedException ie) {
                LOG.warn(ie.getMessage(), ie);
                Thread.currentThread().interrupt();
                return 0;
            } catch (ExecutionException ee) {
                LOG.error(ee.getMessage(), ee);
                return 0;
            }

        } else {
            return thumb.getSize("handle");
        }
    }

    @Override
    protected Node getFunctionValue(final Node node, final Parameters parameters) {
        long result = wait(node);
        if (LOG.isDebugEnabled()) {
            LOG.debug("result: " + result);
        }
        if (result < 1) {
            return ThumbNailFunction.getDefault(node.getCloud());   // TODO: does this work? do we ever get a default?
        }
        return node;
    }


}
