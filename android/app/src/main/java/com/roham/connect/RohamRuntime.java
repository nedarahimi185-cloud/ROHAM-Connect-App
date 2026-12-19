package com.roham.connect;

import java.util.ArrayList;
import java.util.List;

public final class RohamRuntime {
    public interface Listener {
        void onCallEvent(String callId, String state, String number, String name);
        void onSmsReceived(String id, String number, String name, String body, long timestamp);
        void onSmsStatus(String requestId, String status);
    }

    private static final class Event {
        final int kind;
        final String a;
        final String b;
        final String c;
        final String d;
        final long timestamp;

        Event(int kind, String a, String b, String c, String d, long timestamp) {
            this.kind = kind;
            this.a = a;
            this.b = b;
            this.c = c;
            this.d = d;
            this.timestamp = timestamp;
        }
    }

    private static final List<Event> queue = new ArrayList<>();
    private static Listener listener;

    private RohamRuntime() {}

    public static void setListener(Listener newListener) {
        List<Event> pending;
        synchronized (RohamRuntime.class) {
            listener = newListener;
            pending = new ArrayList<>(queue);
            queue.clear();
        }
        if (newListener != null) {
            for (Event event : pending) {
                deliver(newListener, event);
            }
        }
    }

    public static void clearListener(Listener oldListener) {
        synchronized (RohamRuntime.class) {
            if (listener == oldListener) {
                listener = null;
            }
        }
    }

    public static void emitCall(String callId, String state, String number, String name) {
        Event event = new Event(0, callId, state, number, name, 0);
        dispatch(event);
    }

    public static void emitSms(String id, String number, String name, String body, long timestamp) {
        Event event = new Event(1, id, number, name, body, timestamp);
        dispatch(event);
    }

    public static void emitSmsStatus(String requestId, String status) {
        Event event = new Event(2, requestId, status, null, null, 0);
        dispatch(event);
    }

    private static void dispatch(Event event) {
        Listener current;
        synchronized (RohamRuntime.class) {
            current = listener;
            if (current == null) {
                if (queue.size() > 120) {
                    queue.remove(0);
                }
                queue.add(event);
                return;
            }
        }
        deliver(current, event);
    }

    private static void deliver(Listener target, Event event) {
        if (target == null) return;
        try {
            if (event.kind == 0) {
                target.onCallEvent(event.a, event.b, event.c, event.d);
            } else if (event.kind == 1) {
                target.onSmsReceived(event.a, event.b, event.c, event.d, event.timestamp);
            } else if (event.kind == 2) {
                target.onSmsStatus(event.a, event.b);
            }
        } catch (Exception exception) {
            AppLog.e("Runtime event failed", exception);
        }
    }
}
