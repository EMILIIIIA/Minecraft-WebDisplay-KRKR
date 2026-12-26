/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

package net.montoyo.wd.miniserv.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.montoyo.wd.miniserv.*;
import net.montoyo.wd.net.server_bound.C2SMessageMiniservConnect;
import net.montoyo.wd.utilities.Log;

import javax.crypto.*;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.SocketChannel;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayDeque;
import java.util.UUID;

public class Client extends AbstractClient implements Runnable {

    private static Client instance;

    public static synchronized Client getInstance() {
        if(instance == null)
            instance = new Client();

        return instance;
    }

    private final SecureRandom random = new SecureRandom();
    private KeyPair keyPair;
    private byte[] key;
    private SocketAddress address;
    private volatile boolean running;
    private volatile boolean connected;
    private final ByteBuffer readBuffer = ByteBuffer.allocateDirect(8192);
    private volatile Thread thread;
    private UUID clientUUID;
    private final ArrayDeque<ClientTask> tasks = new ArrayDeque<>();
    private ClientTask currentTask;
    private volatile boolean authenticated;
    private long lastPingTime;

    public C2SMessageMiniservConnect beginConnection() {
        if(keyPair == null) {
            try {
                KeyPairGenerator keygen = KeyPairGenerator.getInstance("RSA");
                keygen.initialize(KeyParameters.RSA_KEY_SIZE);
                keyPair = keygen.generateKeyPair();
            } catch(NoSuchAlgorithmException ex) {
                Log.warningEx("RSA is unsupported?!?!", ex);
                return null;
            }
        }

        RSAPublicKey pubKey = (RSAPublicKey) keyPair.getPublic();
        return new C2SMessageMiniservConnect(pubKey.getModulus().toByteArray(), pubKey.getPublicExponent().toByteArray());
    }

    public boolean decryptKey(byte[] encKey) {
        try {
            Cipher cipher = Cipher.getInstance(KeyParameters.RSA_CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, keyPair.getPrivate(), random);
            key = cipher.doFinal(encKey);
            return true;
        } catch(NoSuchAlgorithmException | NoSuchPaddingException ex) {
            Log.warningEx("%s unsupported...", ex, KeyParameters.RSA_CIPHER);
        } catch(InvalidKeyException ex) {
            Log.warningEx("The generated key is invalid...", ex);
        } catch(IllegalBlockSizeException | BadPaddingException ex) {
            Log.warningEx("Could not decrypt key", ex);
        }

        return false;
    }

    private byte[] authenticate(byte[] challenge) {
        try {
            Mac mac = Mac.getInstance(KeyParameters.MAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, KeyParameters.MAC_ALGORITHM));
            return mac.doFinal(challenge);
        } catch(NoSuchAlgorithmException ex) {
            Log.warningEx("%s unsupported...", ex, KeyParameters.MAC_ALGORITHM);
        } catch(InvalidKeyException ex) {
            Log.warningEx("The key given by the server is invalid", ex);
        }

        return null;
    }

    public synchronized void start(SocketAddress addr) {
        if (thread != null) {
            Log.warning("MiniServ client already running or stopping");
            return;
        }
        address = addr;
        thread = new Thread(this, "MiniServClient");
        thread.setDaemon(true);
        running = true;
        connected = false;
        thread.start();
    }

    public void stop() {
        Thread worker;
        synchronized (this) {
            worker = thread;
            if (worker == null) return;
            if (running) {
                running = false;
                if (connected) selector.wakeup();
                else worker.interrupt(); // Cancel a blocking SocketChannel.connect, even before registration.
            }
        }
        if (worker == Thread.currentThread()) return;
        try {
            worker.join(2000L);
            if (worker.isAlive()) Log.warning("MiniServ client is still stopping after 2 seconds");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            Log.warning("Interrupted while waiting for MiniServ client to stop");
        }
    }

    @Override
    public void run() {
        try {
            if (!running) return;
            Player player = Minecraft.getInstance().player;
            if (player == null) return;
            clientUUID = player.getGameProfile().getId();

            try (Selector io = Selector.open(); SocketChannel channel = SocketChannel.open()) {
                channel.connect(address);
                channel.configureBlocking(false);
                synchronized (this) {
                    if (!running) return;
                    selector = io;
                    socket = channel;
                    selKey = channel.register(io, SelectionKey.OP_READ);
                    connected = true;
                }
                runConnected();
            }
        } catch (IOException | RuntimeException failure) {
            if (running) Log.errorEx("MiniServ client connection failed", failure);
        } finally {
            synchronized (this) {
                connected = false;
                running = false;
                authenticated = false;
                selector = null;
                socket = null;
                selKey = null;
            }
            try {
                finishTask(currentTask);
                currentTask = null;
                while (true) {
                    ClientTask pending;
                    synchronized (tasks) { pending = tasks.poll(); }
                    if (pending == null) break;
                    finishTask(pending);
                }
            } finally {
                clearSendQueue();
                thread = null;
            }
        }
    }

    private static void finishTask(ClientTask task) {
        if (task == null) return;
        try {
            task.abort();
            task.onFinished();
        } catch (RuntimeException failure) {
            Log.warningEx("Could not finish MiniServ task during shutdown", failure);
        }
    }

    private void runConnected() throws IOException {
        Log.info("Miniserv client connected!");

        OutgoingPacket connPacket = new OutgoingPacket();
        connPacket.writeByte(PacketID.INIT_CONN.ordinal());
        connPacket.writeLong(clientUUID.getMostSignificantBits());
        connPacket.writeLong(clientUUID.getLeastSignificantBits());
        sendPacket(connPacket);
        lastPingTime = System.currentTimeMillis();

        while (running) unsafeLoop();
    }

    private void unsafeLoop() throws IOException {
        long timeBeforePing = Constants.CLIENT_PING_PERIOD - (System.currentTimeMillis() - lastPingTime);
        selector.select(Math.max(1L, timeBeforePing));
        if (!running) return;

        if(currentTask == null || currentTask.isCanceled())
            nextTask();

        var keys = selector.selectedKeys().iterator();
        while (running && keys.hasNext()) {
            SelectionKey key = keys.next();
            keys.remove();
            if (!key.isValid()) continue;
            if(key.isReadable()) {
                readBuffer.clear();
                int rd = socket.read(readBuffer);

                if(rd < 0) {
                    Log.warning("Connection was closed, stopping...");
                    running = false;
                } else if(rd > 0) {
                    readBuffer.position(0);
                    readBuffer.limit(rd);
                    readyRead(readBuffer);
                }
            }

            if (running && key.isValid() && key.isWritable()) readyWrite();
        }

        if (!running) return;
        long t = System.currentTimeMillis();
        if(t - lastPingTime >= Constants.CLIENT_PING_PERIOD) {
            OutgoingPacket pkt = new OutgoingPacket();
            pkt.writeByte(PacketID.PING.ordinal());
            sendPacket(pkt);
            lastPingTime = t;
        }
    }

    @Override
    protected void onWriteError() {
        running = false;
        Log.error("Write error, stopping...");
    }

    @PacketHandler(PacketID.AUTHENTICATE)
    public void handleAuth(DataInputStream dis) throws IOException {
        int len = dis.readByte();
        byte[] challenge = new byte[len];
        dis.readFully(challenge);
        byte[] mac = authenticate(challenge);

        OutgoingPacket pkt = new OutgoingPacket();
        pkt.writeByte(PacketID.AUTHENTICATE.ordinal());
        pkt.writeByte(mac.length);
        pkt.writeBytes(mac);
        sendPacket(pkt);

        Log.info("Miniserv client authenticated");

        synchronized(this) {
            authenticated = true;
        }
    }

    @PacketHandler(PacketID.BEGIN_FILE_UPLOAD)
    public void handleBeginUpload(DataInputStream dis) throws IOException {
        if(currentTask instanceof ClientTaskUploadFile)
            ((ClientTaskUploadFile) currentTask).onReceivedUploadStatus(dis.readByte());
    }

    @PacketHandler(PacketID.FILE_STATUS)
    public void handleFileStatus(DataInputStream dis) throws IOException {
        if(currentTask instanceof ClientTaskUploadFile)
            ((ClientTaskUploadFile) currentTask).onUploadFinishedStatus(dis.readByte());
    }

    @PacketHandler(PacketID.GET_FILE)
    public void handleGetFile(DataInputStream dis) throws IOException {
        if(currentTask instanceof ClientTaskGetFile)
            ((ClientTaskGetFile) currentTask).onGetFileResponse(dis.readByte());
        else if(currentTask instanceof ClientTaskCheckFile)
            ((ClientTaskCheckFile) currentTask).onStatus(dis.readByte());
    }

    @PacketHandler(PacketID.FILE_PART)
    public void handleFilePart(DataInputStream dis) throws IOException {
        if(currentTask instanceof ClientTaskGetFile) {
            int len = dis.readShort() & 0xFFFF;
            ((ClientTaskGetFile) currentTask).onData(getCurrentPacketRawData(), len);
        }
    }

    @PacketHandler(PacketID.QUOTA)
    public void handleQuota(DataInputStream dis) throws IOException {
        long q = dis.readLong();
        long m = dis.readLong();

        if(currentTask instanceof ClientTaskGetQuota)
            ((ClientTaskGetQuota) currentTask).onQuotaData(q, m);
    }

    @PacketHandler(PacketID.LIST)
    public void handleList(DataInputStream dis) throws IOException {
        int cnt = dis.readByte() & 0xFF;
        String[] files = new String[cnt];

        for(int i = 0; i < cnt; i++)
            files[i] = readString(dis);

        if(currentTask instanceof ClientTaskGetFileList)
            ((ClientTaskGetFileList) currentTask).onFileList(files);
    }

    @PacketHandler(PacketID.DELETE)
    public void handleDelete(DataInputStream dis) throws IOException {
        if(currentTask instanceof ClientTaskDeleteFile)
            ((ClientTaskDeleteFile) currentTask).onStatusPacket(dis.readByte());
    }

    public void nextTask() {
        if(currentTask != null)
            currentTask.onFinished();

        synchronized(tasks) {
            currentTask = tasks.poll();
        }

        if(currentTask != null)
            currentTask.start();
    }

    public synchronized boolean addTask(ClientTask task) {
        if (!running || !authenticated || !connected || !selector.isOpen()) return false;
        synchronized (tasks) {
            tasks.offer(task);
        }
        selector.wakeup();
        return true;
    }

    public synchronized void wakeup() {
        if (connected) selector.wakeup();
    }

    @Override
    protected void onDataSent() {
        lastPingTime = System.currentTimeMillis();
    }

}
