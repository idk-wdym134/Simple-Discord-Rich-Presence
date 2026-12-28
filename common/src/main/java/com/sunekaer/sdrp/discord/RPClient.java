package com.sunekaer.sdrp.discord;

import com.jagrosh.discordipc.IPCClient;
import com.jagrosh.discordipc.IPCListener;
import com.jagrosh.discordipc.entities.Callback;
import com.jagrosh.discordipc.entities.RichPresence;
import com.jagrosh.discordipc.entities.pipe.PipeStatus;
import com.jagrosh.discordipc.exceptions.NoDiscordClientException;
import com.sunekaer.sdrp.SDRP;
import com.sunekaer.sdrp.config.SDRPConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.client.MinecraftClient;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Events handled:
 * - Startup (Loading)
 * - Gui (Main Menu)
 * - Join World (Show the dimension)
 */
public class RPClient {
    private static final Logger LOGGER = LoggerFactory.getLogger(RPClient.class);
    public static final ScheduledExecutorService EXECUTOR_SERVICE = Executors.newSingleThreadScheduledExecutor(factory -> {
        // Make sure we close with the game
        Thread thread = new Thread(factory);
        thread.setName("SDRP-Discord-RPC-Thread");
        thread.setDaemon(true);
        return thread;
    });

    private IPCClient client = null;
    private RichPresence currentState = null;
    private final boolean androidRuntime = AndroidNativeBridge.isAndroidRuntime();
    private volatile boolean androidStarted;

    public final ArrayBlockingQueue<RichPresence> stateUpdateQueue = new ArrayBlockingQueue<>(24);

    public RPClient() {
        if (!SDRPConfig.enabled.get()) {
            LOGGER.info("Preventing Simple Discord Rich Presence from starting as it's disabled");
            return;
        }

        LOGGER.info("Setting up discord client");
        EXECUTOR_SERVICE.submit(this::connectClient);
        EXECUTOR_SERVICE.scheduleAtFixedRate(this::processStateQueue, 0, 1, TimeUnit.SECONDS);
        EXECUTOR_SERVICE.scheduleAtFixedRate(this::maintainCorrectState, 1000, 1000 * 120, TimeUnit.MILLISECONDS);
    }

    /**
     * We connect the client outside the main thread to attempt to avoid blocking code. As this is the only location
     * we set the client, we should avoid any CME's
     */
    private void connectClient() {
        if (androidRuntime) {
            try {
                // Load the Discord Partner SDK on Minecraft's client thread. Its JNI_OnLoad
                // performs JVM class lookups; MJLauncher uses a custom OpenJDK runtime, so avoid
                // invoking the SDK loader from SDRP's scheduled worker thread.
                CompletableFuture<Boolean> loadResult = new CompletableFuture<>();
                MinecraftClient.getInstance().execute(() -> {
                    try {
                        loadResult.complete(AndroidNativeBridge.start(SDRPConfig.clientId.get()));
                    } catch (Throwable error) {
                        loadResult.completeExceptionally(error);
                    }
                });
                androidStarted = loadResult.get(30, TimeUnit.SECONDS);
                if (androidStarted) {
                    LOGGER.info("Discord Android direct RPC started; no companion app or OAuth is used");
                    setState(State.LOADING_STATE.createPresence());
                } else {
                    LOGGER.error("Discord Android native RPC worker could not start");
                }
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                LOGGER.error("Interrupted while waiting for Discord Android RPC initialization", error);
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException
                     | RuntimeException | LinkageError error) {
                LOGGER.error("Unable to initialize Discord Android direct RPC", error);
            }
            return;
        }

        if (this.client != null) return;
        this.client = new IPCClient(SDRPConfig.clientId.get());
        this.client.setListener(new IPCListener() {
            public void onReady(IPCClient client) {
                LOGGER.info("Discord client ready");
                setState(State.LOADING_STATE.createPresence());
            }
        });

        try {
            this.client.connect();
        } catch (NoDiscordClientException e) {
            LOGGER.error("Unable to connect to the discord client", e);
        }
    }

    /**
     * Takes the first item of the queue and submits it to the client, we'll avoid doing this if the queue
     * is empty, the client isn't connected or the client is unset
     */
    private void processStateQueue() {
        if (androidRuntime) {
            if (!androidStarted || stateUpdateQueue.isEmpty()) return;
            RichPresence state = stateUpdateQueue.poll();
            if (state == null) return;
            try {
                AndroidNativeBridge.update(state);
                if (SDRPConfig.logState.get()) {
                    LOGGER.info("Queued Android Discord presence: {}", state.toJson());
                }
            } catch (RuntimeException | LinkageError error) {
                LOGGER.error("Failed to send presence through Discord Android RPC", error);
            }
            return;
        }

        if (this.client == null || this.client.getStatus() != PipeStatus.CONNECTED) return;
        if (stateUpdateQueue.isEmpty()) return;
        RichPresence state = stateUpdateQueue.poll();
        if (state == null) return;

        this.client.sendRichPresence(state, new Callback((s) -> {}, (e) -> {
            if (SDRPConfig.logState.get()) {
                LOGGER.error("Failed to send state to discord: {}\n {}", state.toJson().toString(), e);
            }
        }));

        if (SDRPConfig.logState.get()) {
            LOGGER.info("Sent state to discord: {}", state.toJson().toString());
        }
    }

    /**
     * Runs every couple of minutes to ensure the current state is maintained in the client's state.
     */
    private void maintainCorrectState() {
        if (currentState != null && (androidRuntime
                ? androidStarted
                : client != null && client.getStatus() == PipeStatus.CONNECTED)) {
            setState(currentState);
        }
    }

    /**
     * Simply takes and item and attempts to add it to the queue, if the queue is full, we catch the exception as
     * logically the queue should never be full as long as the client is alive and processing.
     *
     * It's important that we use a backing, threadsafe, queue here as the client might not be ready, thus we need
     * to preserve the states until it is. This is likely overkill as we could easily ignore some failed states, but
     * I like the backup.
     *
     * @param context the state update for the client
     */
    public void setState(RichPresence context) {
        // Don't work if it's disabled
        if (!SDRPConfig.enabled.get()) {
            return;
        }

        currentState = context;
        try {
            stateUpdateQueue.add(context);
        } catch (IllegalStateException exception) {
            LOGGER.warn("Attempted to add context to update queue, operation failed due to a full list, something is likely wrong here or the discord client isn't present");
        }
    }

    public RichPresence getCurrentState() {
        return currentState;
    }

    public IPCClient getClient() {
        return client;
    }

    public void shutdown() {
        if (androidRuntime && androidStarted) {
            try {
                AndroidNativeBridge.stop();
            } catch (RuntimeException | LinkageError error) {
                LOGGER.warn("Could not stop Discord Android RPC cleanly", error);
            } finally {
                androidStarted = false;
            }
        }
    }
}
