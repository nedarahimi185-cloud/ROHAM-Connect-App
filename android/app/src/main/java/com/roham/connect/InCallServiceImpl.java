package com.roham.connect;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.InCallService;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class InCallServiceImpl extends InCallService {
    private static volatile InCallServiceImpl instance;
    private static final Map<String, Session> sessions = new ConcurrentHashMap<>();

    private static final class Session {
        final String id;
        final Call call;
        String number;
        String name;
        boolean incoming;
        boolean wasActive;
        boolean endedEmitted;

        Session(String id, Call call, String number, String name, boolean incoming) {
            this.id = id;
            this.call = call;
            this.number = number;
            this.name = name;
            this.incoming = incoming;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public void onDestroy() {
        instance = null;
        sessions.clear();
        super.onDestroy();
    }

    public static boolean isAvailable() {
        return instance != null;
    }

    @Override
    public void onCallAdded(Call call) {
        super.onCallAdded(call);
        Call.Details details = call.getDetails();
        String id = null;
        if (details != null && details.getIntentExtras() != null) {
            id = details.getIntentExtras().getString("roham_call_id");
        }
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString();
        }
        String number = "";
        if (details != null && details.getHandle() != null) {
            Uri handle = details.getHandle();
            number = handle.getSchemeSpecificPart() == null ? "" : handle.getSchemeSpecificPart();
        }
        String name = details == null ? null : details.getCallerDisplayName();
        if (name != null && name.equals(number)) {
            name = null;
        }
        boolean incoming = details == null || details.getCallDirection() == Call.Details.DIRECTION_INCOMING;
        Session session = new Session(id, call, number, name, incoming);
        session.wasActive = call.getState() == Call.STATE_ACTIVE;
        sessions.put(id, session);
        final String callId = id;
        call.registerCallback(new Call.Callback() {
            @Override
            public void onStateChanged(Call changedCall, int state) {
                Session current = sessions.get(callId);
                if (current == null) return;
                if (state == Call.STATE_ACTIVE) {
                    current.wasActive = true;
                }
                if (state == Call.STATE_RINGING) {
                    return;
                }
                if (state == Call.STATE_DISCONNECTED) {
                    return;
                }
                RohamRuntime.emitCall(callId, stateName(state), current.number, current.name);
            }
        }, new Handler(Looper.getMainLooper()));
        if (call.getState() == Call.STATE_RINGING) {
            RohamRuntime.emitCall(id, "incoming", number, name);
        } else {
            RohamRuntime.emitCall(id, stateName(call.getState()), number, name);
        }
    }

    @Override
    public void onCallRemoved(Call call) {
        Session found = null;
        for (Session session : sessions.values()) {
            if (session.call == call) {
                found = session;
                break;
            }
        }
        if (found != null) {
            sessions.remove(found.id);
            if (!found.wasActive && found.incoming) {
                RohamRuntime.emitCall(found.id, "missed", found.number, found.name);
            } else {
                RohamRuntime.emitCall(found.id, "ended", found.number, found.name);
            }
        }
        super.onCallRemoved(call);
    }

    private static String stateName(int state) {
        switch (state) {
            case Call.STATE_RINGING:
                return "incoming";
            case Call.STATE_ACTIVE:
                return "active";
            case Call.STATE_HOLDING:
                return "held";
            case Call.STATE_DISCONNECTED:
            case Call.STATE_DISCONNECTING:
                return "ended";
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING:
            case Call.STATE_SELECT_PHONE_ACCOUNT:
            case Call.STATE_NEW:
            default:
                return "dialing";
        }
    }

    public static void answer(String callId) {
        Session session = sessions.get(callId);
        if (session == null) return;
        try {
            if (session.call.getState() == Call.STATE_RINGING) {
                session.call.answer(0);
            }
        } catch (Exception exception) {
            AppLog.e("InCall answer failed", exception);
        }
    }

    public static void end(String callId, boolean reject) {
        Session session = sessions.get(callId);
        if (session == null) return;
        try {
            if (reject && session.call.getState() == Call.STATE_RINGING) {
                session.call.reject(false, null);
            } else {
                session.call.disconnect();
            }
        } catch (Exception exception) {
            AppLog.e("InCall end failed", exception);
        }
    }

    public static void hold(String callId, boolean hold) {
        Session session = sessions.get(callId);
        if (session == null) return;
        try {
            if (hold) {
                session.call.hold();
            } else {
                session.call.unhold();
            }
        } catch (Exception exception) {
            AppLog.e("InCall hold failed", exception);
        }
    }

    public static void dtmf(String callId, String digits) {
        Session session = sessions.get(callId);
        if (session == null || digits == null) return;
        Handler handler = new Handler(Looper.getMainLooper());
        try {
            for (int index = 0; index < digits.length(); index++) {
                char digit = digits.charAt(index);
                session.call.playDtmfTone(digit);
                handler.postDelayed(() -> {
                    try {
                        session.call.stopDtmfTone();
                    } catch (Exception ignored) {}
                }, 150);
            }
        } catch (Exception exception) {
            AppLog.e("InCall DTMF failed", exception);
        }
    }
}
