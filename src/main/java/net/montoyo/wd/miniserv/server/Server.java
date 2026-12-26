/*
 * Copyright (C) 2018 BARBOTIN Nicolas
 */

package net.montoyo.wd.miniserv.server;

import net.montoyo.wd.WebDisplays;
import net.montoyo.wd.utilities.Log;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayList;
import java.util.HashMap;

public class Server implements Runnable {

    private static final Server INSTANCE = new Server();

    public static Server getInstance() {
        return INSTANCE;
    }

    private ServerSocketChannel server;
    private Selector selector;
    private int port = 25566;
    private final ArrayList<ServerClient> clientList = new ArrayList<>();
    private final HashMap<SocketChannel, ServerClient> clientMap = new HashMap<>();
    private final ByteBuffer readBuffer = ByteBuffer.allocateDirect(8192);
    private final ClientManager clientMgr = new ClientManager();
    private File directory;
    private volatile boolean running;
    private volatile Thread thread;

    public int getPort() {return port;}
    public void setPort(int p) {
        port = p;
    }

    public void start() {
        start(new InetSocketAddress(port));
    }

    synchronized void start(InetSocketAddress address) {
        if (thread != null) return;
        try {
            server = ServerSocketChannel.open();
            server.bind(address);
            server.configureBlocking(false);
            selector = Selector.open();
            server.register(selector, SelectionKey.OP_ACCEPT);
            thread = new Thread(this, "MiniServServer");
            thread.setDaemon(true);
            running = true;
            thread.start();
        } catch (IOException | RuntimeException failure) {
            cleanup();
            Log.errorEx("MiniServ could not start on %s", failure, address);
        }
    }

    public void stopServer() throws IOException {
        Thread worker;
        synchronized (this) {
            worker = thread;
            if (worker == null) return;
            running = false;
            // Only the selector thread closes registered channels, including the listener.
            selector.wakeup();
        }
        if (worker == Thread.currentThread()) return;
        try {
            worker.join(2000L);
            if (worker.isAlive()) Log.warning("MiniServ is still stopping after 2 seconds");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            Log.warning("Interrupted while waiting for MiniServ to stop");
        }
    }

    @Override
    public void run() {
        try {
            while (running) loopUnsafe();
        } catch (IOException | RuntimeException failure) {
            Log.errorEx("MiniServ selector failed", failure);
        } finally {
            cleanup();
        }
    }

    private static void close(java.io.Closeable resource) {
        if (resource == null) return;
        try {
            resource.close();
        } catch (IOException failure) {
            Log.warningEx("Could not close MiniServ resource", failure);
        }
    }

    private synchronized void cleanup() {
        running = false;
        for (ServerClient client : clientList) close(client.getChannel());
        clientList.clear();
        clientMap.clear();
        close(selector);
        close(server);
        selector = null;
        server = null;
        thread = null;
    }

    private void acceptClient() {
        SocketChannel channel = null;
        try {
            channel = server.accept();
            if (channel == null) return;
            channel.configureBlocking(false);
            ServerClient client = new ServerClient(channel, selector);
            clientMap.put(channel, client);
            clientList.add(client);
        } catch (IOException | RuntimeException failure) {
            close(channel);
            Log.warningEx("Could not accept MiniServ client", failure);
        }
    }

    private void loopUnsafe() throws IOException {
        selector.select(1000);
        if (!running) return;

        var keys = selector.selectedKeys().iterator();
        while (running && keys.hasNext()) {
            SelectionKey key = keys.next();
            keys.remove();
            if (!key.isValid()) continue;
            if (key.isAcceptable()) {
                acceptClient();
                continue;
            }

            ServerClient client = clientMap.get(key.channel());
            if (client == null) {
                key.cancel();
                close(key.channel());
                continue;
            }
            try {
                if (key.isReadable()) {
                    readBuffer.clear();
                    int bytes = client.getChannel().read(readBuffer);
                    if (bytes < 0) client.setShouldRemove();
                    else if (bytes > 0) client.readyRead(readBuffer.flip());
                }
                if (!client.shouldRemove() && key.isValid() && key.isWritable()) client.readyWrite();
            } catch (java.nio.channels.CancelledKeyException disconnected) {
                client.setShouldRemove();
            } catch (IOException | RuntimeException failure) {
                Log.warningEx("MiniServ client I/O failed", failure);
                client.setShouldRemove();
            }
        }

        long ctime = System.currentTimeMillis();
        for(int i = clientList.size() - 1; i >= 0; i--) {
            ServerClient cli = clientList.get(i);

            if(cli.shouldRemove())
                removeClient(cli);
            else if(cli.hasTimedOut(ctime)) {
                Log.info("Client %s has timed out!", cli.getUUIDString());
                removeClient(cli);
            }
        }
    }

    private void removeClient(ServerClient cli) {
        clientMap.remove(cli.getChannel());
        clientList.remove(cli);
        close(cli.getChannel());
    }

    public ClientManager getClientManager() {
        return clientMgr;
    }

    public void setDirectory(File dir) {
        if(!dir.exists()) {
            if(!dir.mkdir())
                Log.warning("Could not create miniserv storage directory %s", dir.getAbsolutePath());
        }

        directory = dir;
    }

    public File getDirectory() {
        return directory;
    }

    public long getMaxQuota() {
        return WebDisplays.INSTANCE.miniservQuota;
    }

}
