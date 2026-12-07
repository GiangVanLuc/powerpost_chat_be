package com.powerpost.call;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * userId -> the one active call of that user (report 3.5.4: "mỗi người dùng chỉ thuộc tối đa một
 * cuộc gọi hoạt động").
 *
 * <p>{@link #reserve} books caller and callee together in one critical section. The two per-user
 * locks are always taken smaller id first, so "A calls B" and "B calls A" at the same instant cannot
 * deadlock; whoever comes second sees the other booking and gets {@code call.busy}.
 */
@Component
public class ActiveCallRegistry {

    private final Map<Long, ActiveCall> byUser = new ConcurrentHashMap<>();
    private final Map<String, ActiveCall> byId = new ConcurrentHashMap<>();
    private final Map<Long, Object> locks = new ConcurrentHashMap<>();

    /** Books both users for {@code call}; false if either of them is already in a call. */
    public boolean reserve(ActiveCall call) {
        Long low = Math.min(call.callerId, call.calleeId);
        Long high = Math.max(call.callerId, call.calleeId);
        synchronized (lockFor(low)) {
            synchronized (lockFor(high)) {
                if (byUser.containsKey(call.callerId) || byUser.containsKey(call.calleeId)) {
                    return false;
                }
                byUser.put(call.callerId, call);
                byUser.put(call.calleeId, call);
                byId.put(call.id, call);
                return true;
            }
        }
    }

    /** Frees both users (only if they are still booked for this very call). */
    public void release(ActiveCall call) {
        Long low = Math.min(call.callerId, call.calleeId);
        Long high = Math.max(call.callerId, call.calleeId);
        synchronized (lockFor(low)) {
            synchronized (lockFor(high)) {
                byUser.remove(call.callerId, call);
                byUser.remove(call.calleeId, call);
                byId.remove(call.id, call);
            }
        }
    }

    public ActiveCall get(String callId) {
        return callId == null ? null : byId.get(callId);
    }

    public ActiveCall ofUser(Long userId) {
        return byUser.get(userId);
    }

    public boolean isBusy(Long userId) {
        return byUser.containsKey(userId);
    }

    private Object lockFor(Long userId) {
        return locks.computeIfAbsent(userId, id -> new Object());
    }
}
