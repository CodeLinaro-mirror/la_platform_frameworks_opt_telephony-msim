/*
 * Copyright (c) 2014, The Linux Foundation. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are
 * met:
 *     * Redistributions of source code must retain the above copyright
 *       notice, this list of conditions and the following disclaimer.
 *     * Redistributions in binary form must reproduce the above
 *       copyright notice, this list of conditions and the following
 *       disclaimer in the documentation and/or other materials provided
 *       with the distribution.
 *     * Neither the name of The Linux Foundation nor the names of its
 *       contributors may be used to endorse or promote products derived
 *       from this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED "AS IS" AND ANY EXPRESS OR IMPLIED
 * WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF
 * MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NON-INFRINGEMENT
 * ARE DISCLAIMED.  IN NO EVENT SHALL THE COPYRIGHT OWNER OR CONTRIBUTORS
 * BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR
 * BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY,
 * WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE
 * OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN
 * IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 *
 */

package com.codeaurora.telephony.msim;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.AsyncResult;
import android.os.Handler;
import android.os.Message;
import android.os.Registrant;
import android.os.RegistrantList;
import android.os.SystemProperties;
import android.provider.Settings.SettingNotFoundException;
import android.telephony.MSimTelephonyManager;
import android.telephony.Rlog;
import android.telephony.TelephonyManager;

import com.android.internal.telephony.CommandException;
import com.android.internal.telephony.CommandsInterface;
import com.android.internal.telephony.Phone;
import com.android.internal.telephony.PhoneConstants;
import com.android.internal.telephony.RILConstants;
import com.android.internal.telephony.TelephonyIntents;

import com.android.internal.telephony.RIL;
import com.android.internal.telephony.uicc.IccUtils;


import com.codeaurora.telephony.msim.Subscription.SubscriptionStatus;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import java.util.Collections;
import java.util.List;
import java.util.ArrayList;

/*
 * ModemStackController: Utility to provide the Stack capabilites and binding/unbinding
 * of Stacks based on client preference.
 * Includes:
 *    CurrentStackIds
 *    PreferredStackIds
 *    ModemCapabilities
 * Provides:
 *    Crossmapping (i.e. Binding/unbinding of stacks)
 *    RAT Capabilities of Stack for a sub.
 *    Current stack for a sub
 * Notifies:
 *    Stack Ready after update binding is completed to registrants.
 */

public class ModemStackController extends Handler {
    static final String LOG_TAG = "ModemStackController";

    //Utility class holding modem capabilities information per stack.
    public class ModemCapabilityInfo {
        private int mStackId;
        //bit vector mask of all suported RATs
        private int mSupportedRatBitMask;
        private int mVoiceDataCap;
        private int mMaxDataCap;

        public ModemCapabilityInfo(int stackId, int supportedRatBitMask,
                int voiceCap, int dataCap) {
            mStackId = stackId;
            mSupportedRatBitMask = supportedRatBitMask;
            mVoiceDataCap = voiceCap;
            mMaxDataCap = dataCap;
        }

        public int getSupportedRatBitMask() { return mSupportedRatBitMask;}

        public int getStackId() { return mStackId;}
        public int getMaxDataCap() { return mMaxDataCap;}

        public String toString() {
            return "[stack = " + mStackId + ", SuppRatBitMask = "
                + mSupportedRatBitMask + ", voiceDataCap = "
                + mVoiceDataCap + ", maxDataCap = "
                + mMaxDataCap +"]";
        }
    };

    //***** Events
    private static final int CMD_DEACTIVATE_ALL_SUBS = 1;
    private static final int EVENT_GET_MODEM_CAPS_DONE = 2;
    private static final int CMD_TRIGGER_UNBIND = 3;
    private static final int EVENT_UNBIND_DONE = 4;
    private static final int CMD_TRIGGER_BIND = 5;
    private static final int EVENT_BIND_DONE = 6;
    private static final int EVENT_SET_PREF_MODE_DONE = 7;
    public  static final int EVENT_SUB_DEACTIVATED = 8;
    private static final int EVENT_RADIO_AVAILABLE = 9;
    private static final int EVENT_MODEM_CAPABILITY_CHANGED = 10;

    //*****States
    private static final int STATE_UNKNOWN = 1;
    private static final int STATE_GOT_MODEM_CAPS = 2;
    private static final int STATE_SUB_DEACT = 3;
    private static final int STATE_UNBIND = 4;
    private static final int STATE_BIND = 5;
    private static final int STATE_SUB_ACT = 6;
    private static final int STATE_SET_PREF_MODE = 7;

    //*****Constants
    private static final int BIND_TO_STACK = 1;
    private static final int UNBIND_TO_STACK = 0;
    private static final int GET_MODEM_CAPS_BUFFER_LEN = 7;
    private static final int SUCCESS = 1;
    private static final int FAILURE = 0;
    private static final int PRIMARY_STACK_ID = 0;

    //***** Class Variables
    private static ModemStackController sModemStackController;
    private CommandsInterface[] mCi;
    private Context mContext;
    private int mNumPhones = MSimTelephonyManager.getDefault().getPhoneCount();
    private int mActiveSubCount = 0;
    private int mDeactivedSubCount = 0;
    private int[] mPreferredStackId = new int[mNumPhones];
    private int[] mCurrentStackId = new int[mNumPhones];
    private int[] mPrefNwMode = new int[mNumPhones];
    private int[] mSubState = new int[mNumPhones];
    private boolean mIsStackReady = false;
    private boolean mIsRecoveryInProgress = false;
    private boolean mIsPhoneInEcbmMode = false;
    private boolean mModemRatCapabilitiesAvailable = false;
    private boolean[] mCmdFailed = new boolean[mNumPhones];
    private RegistrantList mStackReadyRegistrants = new RegistrantList();
    private RegistrantList mModemRatCapsAvailableRegistrants = new RegistrantList();
    private RegistrantList mModemDataCapsAvailableRegistrants = new RegistrantList();
    private Message mUpdateStackMsg;

    //Modem capabilities as per StackId
    private ModemCapabilityInfo[] mModemCapInfo = null;

    private BroadcastReceiver mEcbmReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (TelephonyIntents.ACTION_EMERGENCY_CALLBACK_MODE_CHANGED.
                        equals(intent.getAction())) {
                    if (intent.getBooleanExtra(PhoneConstants.PHONE_IN_ECM_STATE, false)) {
                        logd("Device is in ECBM Mode");
                        mIsPhoneInEcbmMode = true;
                    } else {
                        logd("Device is out of ECBM Mode");
                        mIsPhoneInEcbmMode = false;
                    }
                }
            }};

    //***** Class Methods
    public static ModemStackController make(Context context, MSimUiccController uiccMgr,
            CommandsInterface[] ci) {
        Rlog.d(LOG_TAG, "getInstance");
        if (sModemStackController == null) {
            sModemStackController = new ModemStackController(context, uiccMgr, ci);
        } else {
            throw new RuntimeException("ModemStackController.make() should only be called once");
        }
        return sModemStackController;
    }

    public static ModemStackController getInstance() {
        if (sModemStackController == null) {
            throw new RuntimeException("ModemStackController.getInstance called before make()");
        }
        return sModemStackController;
    }

    //***** Constructor
    private ModemStackController(Context context, MSimUiccController uiccManager,
            CommandsInterface[] ci) {
        logd("Constructor - Enter");

        mCi = ci;
        mContext = context;
        mModemCapInfo = new ModemCapabilityInfo[mNumPhones];

        for (int i = 0; i < mCi.length; i++) {
            mCi[i].registerForAvailable(this, EVENT_RADIO_AVAILABLE, new Integer(i));
            mCi[i].registerForModemCapEvent(this, EVENT_MODEM_CAPABILITY_CHANGED, null);
        }

        for (int i = 0; i < mNumPhones; i++) {
            mPreferredStackId[i] = i;
            mCurrentStackId[i] = i;
            mSubState[i] = STATE_UNKNOWN;
            mCmdFailed[i] = false;
        }

        IntentFilter filter =
                new IntentFilter(TelephonyIntents.ACTION_EMERGENCY_CALLBACK_MODE_CHANGED);
        mContext.registerReceiver(mEcbmReceiver, filter);
        logd("Constructor - Exit");
    }

    @Override
    public void handleMessage(Message msg) {
        AsyncResult ar;
        Integer subId;

        switch(msg.what) {
            case EVENT_RADIO_AVAILABLE:
                ar = (AsyncResult)msg.obj;
                subId = (Integer)ar.userObj;
                logd("EVENT_RADIO_AVAILABLE");
                processRadioAvailable(ar, subId);
                break;

            case EVENT_GET_MODEM_CAPS_DONE:
                ar = (AsyncResult)msg.obj;
                subId = (Integer)ar.userObj;
                logd("EVENT_GET_MODEM_CAPS_DONE");
                onGetModemCapabilityDone(ar, (byte[])ar.result, subId);
                break;

            case EVENT_MODEM_CAPABILITY_CHANGED:
                ar = (AsyncResult)msg.obj;
                logd("EVENT_MODEM_CAPABILITY_CHANGED ar =" + ar);
                onUnsolModemCapabilityChanged(ar);
                break;

            case CMD_DEACTIVATE_ALL_SUBS:
                logd("CMD_DEACTIVATE_ALL_SUBS");
                deactivateAllSubscriptions();
                break;

            case EVENT_SUB_DEACTIVATED:
                ar = (AsyncResult)msg.obj;
                subId = (Integer)ar.userObj;
                logd("EVENT_SUB_DEACTIVATED");
                onSubDeactivated(ar, subId);
                break;

            case CMD_TRIGGER_UNBIND:
                subId = (Integer)msg.obj;
                logd("CMD_TRIGGER_UNBIND");
                unbindStackOnSub(subId);
                break;

            case EVENT_UNBIND_DONE:
                ar = (AsyncResult)msg.obj;
                subId = (Integer)ar.userObj;
                logd("EVENT_UNBIND_DONE");
                onUnbindComplete(ar, subId);
                break;

            case CMD_TRIGGER_BIND:
                subId = (Integer)msg.obj;
                logd("CMD_TRIGGER_BIND");
                bindStackOnSub(subId);
                break;

            case EVENT_BIND_DONE:
                ar = (AsyncResult)msg.obj;
                subId = (Integer)ar.userObj;
                logd("EVENT_BIND_DONE");
                onBindComplete(ar, subId);
                break;

            case EVENT_SET_PREF_MODE_DONE:
                ar = (AsyncResult)msg.obj;
                subId = (Integer)ar.userObj;
                logd("EVENT_SET_PREF_MODE_DONE");
                onSetPrefNwModeDone(ar, subId);
                break;

            default:
                break;
        }

    }

    private void processRadioAvailable(AsyncResult ar, int subId) {
        logd("processRadioAvailable on subId = " + subId);

        if (subId >= 0 && subId < mNumPhones) {
            Message getModemCapsMsg = Message.obtain(this, EVENT_GET_MODEM_CAPS_DONE,
                    new Integer(subId));

            mCi[subId].getModemCapability(getModemCapsMsg);

        } else {
            loge("Invalid Index!!!");
        }
    }

    private void onGetModemCapabilityDone(AsyncResult ar, byte[] result, int subId) {

        if (result == null && ar.exception instanceof CommandException) {
            loge("onGetModemCapabilityDone: EXIT!, result null or Exception =" + ar.exception);
            //On Modem Packages which do not support GetModemCaps RIl will return exception
            //On such Modem packages notify stack is ready so that SUB Activation can continue.
            mIsStackReady = true;
            mStackReadyRegistrants.notifyRegistrants();
            return;
        }

        logd("onGetModemCapabilityDone on subId[" + subId + "] result = " + result);

        if (subId >= 0 && subId < mNumPhones) {
            //Parse response and store it.
            mSubState[subId] = STATE_GOT_MODEM_CAPS;
            parseGetModemCapabilityResponse(result, subId);

            //Wait till we get Modem Capabilities on all subs
            if (areAllSubsinSameState(STATE_GOT_MODEM_CAPS)) {
                notifyModemRatCapabilitiesAvailable();
            }
        } else {
            loge("Invalid Index!!!");
        }
    }

    private void onUnsolModemCapabilityChanged(AsyncResult ar) {
        logd("onUnsolModemCapabilityChanged");
        RIL.UnsolOemHookBuffer unsolOemHookBuffer = (RIL.UnsolOemHookBuffer)ar.result;

        if(unsolOemHookBuffer == null && ar.exception instanceof CommandException) {
            loge("onUnsolModemCapabilityChanged: EXIT!, result null or Exception =" + ar.exception);
            return;

        }
        byte[] data = (byte[])unsolOemHookBuffer.getUnsolOemHookBuffer();
        int subId = unsolOemHookBuffer.getRilInstance();

        logd("onUnsolModemCapabilityChanged on subId = " + subId);

        parseGetModemCapabilityResponse(data, subId);
        notifyModemDataCapabilitiesAvailable();

    }

    private void onSubDeactivated(AsyncResult ar, int subId) {
        SubscriptionStatus subStatus = (SubscriptionStatus)ar.result;
        if (subStatus == null ||
                (subStatus != null && SubscriptionStatus.SUB_DEACTIVATED != subStatus)) {
            loge("onSubDeactivated on subId[" + subId + "] Failed!!!");
            mCmdFailed[subId] = true;
        }

        logd("onSubDeactivated on subId[" + subId + "] subStatus = " + subStatus);

        //avoid duplicate entries
        if (mSubState[subId] == STATE_SUB_DEACT) return;

        mSubState[subId] = STATE_SUB_DEACT;
        mDeactivedSubCount++;

        //Wait till we get Sub Deact response on all active subs
        if (mDeactivedSubCount == mActiveSubCount) {
            //if any deact failed notify registrants to activate any deactivated subs
            //and stop binding process. No need to recover here.
            if (isAnyCmdFailed()) {
                if (mUpdateStackMsg != null) {
                    sendResponseToTarget(mUpdateStackMsg, RILConstants.GENERIC_FAILURE);
                    mUpdateStackMsg = null;
                }
                mIsRecoveryInProgress = false;
                mIsStackReady = true;
                mStackReadyRegistrants.notifyRegistrants();
            } else {
                triggerUnBindingOnAllSubs();
            }
        }
    }

    private void bindStackOnSub(int subId) {
        logd("bindStack " + mPreferredStackId[subId] + " On SubId[" + subId + "]");
        Message msg = Message.obtain(this, EVENT_BIND_DONE, new Integer(subId));
        mCi[subId].updateStackBinding(mPreferredStackId[subId], BIND_TO_STACK, msg);
    }

    private void unbindStackOnSub(int subId) {
        logd("unbindStack " + mCurrentStackId[subId] + " On SubId[" + subId + "]");
        Message msg = Message.obtain(this, EVENT_UNBIND_DONE, new Integer(subId));
        mCi[subId].updateStackBinding(mCurrentStackId[subId], UNBIND_TO_STACK, msg);
    }

    private void onUnbindComplete(AsyncResult ar, int subId) {
        if (ar.exception instanceof CommandException) {
            mCmdFailed[subId] = true;
            loge("onUnbindComplete(" + subId + "): got Exception =" + ar.exception);
        }

        mSubState[subId] = STATE_UNBIND;

        //Wait till we get UNBIND response on all subs
        if (areAllSubsinSameState(STATE_UNBIND)) {
            if (isAnyCmdFailed()) {
                recoverToPrevState();
                return;
            }
            triggerBindingOnAllSubs();
        }
    }

    private void onBindComplete(AsyncResult ar, int subId) {
        if (ar.exception instanceof CommandException) {
            mCmdFailed[subId] = true;
            loge("onBindComplete(" + subId + "): got Exception =" + ar.exception);
        }

        mSubState[subId] = STATE_BIND;

        //Wait till we get BIND response on all subs
        if (areAllSubsinSameState(STATE_BIND)) {
            if (isAnyCmdFailed()) {
                recoverToPrevState();
                return;
            }
            setPrefNwTypeOnAllSubs();
        }
    }

    private void onSetPrefNwModeDone(AsyncResult ar, int subId) {
        if (ar.exception instanceof CommandException) {
            mCmdFailed[subId] = true;
            loge("onSetPrefNwModeDone(SUB:" + subId + "): got Exception =" + ar.exception);
        }

        mSubState[subId] = STATE_SET_PREF_MODE;

        //Wait till we get Set Pref NwMode response on all subs
        if (areAllSubsinSameState(STATE_SET_PREF_MODE)) {
            if (isAnyCmdFailed()) {
                recoverToPrevState();
                return;
            }

            if (mUpdateStackMsg != null) {
                sendResponseToTarget(mUpdateStackMsg, RILConstants.SUCCESS);
                mUpdateStackMsg = null;
            }
            updateNetworkSelectionMode();
            notifyStackReady();
        }
    }

    private void updateNetworkSelectionMode() {
        for (int i = 0; i < mNumPhones; i++) {
            mCi[i].setNetworkSelectionModeAutomatic(null);
        }
    }

    private void triggerUnBindingOnAllSubs() {
        resetSubStates();
        for (int i = 0; i < mNumPhones; i++) {
            sendMessage(obtainMessage(CMD_TRIGGER_UNBIND, new Integer(i)));
        }
    }

    private void triggerBindingOnAllSubs() {
        resetSubStates();
        for (int i = 0; i < mNumPhones; i++) {
            sendMessage(obtainMessage(CMD_TRIGGER_BIND, new Integer(i)));
        }
    }

    private void triggerDeactivationOnAllSubs() {
        resetSubStates();
        sendMessage(obtainMessage(CMD_DEACTIVATE_ALL_SUBS));
    }


    private void setPrefNwTypeOnAllSubs() {
        resetSubStates();
        for (int i = 0; i < mNumPhones; i++) {
            Message resp = obtainMessage(EVENT_SET_PREF_MODE_DONE, new Integer(i));
            mCi[i].setPreferredNetworkType(mPrefNwMode[i], resp);
        }
    }

    private boolean areAllSubsinSameState(int state) {
        for (int subState : mSubState) {
            logd("areAllSubsinSameState state= "+state + " substate="+subState);
            if (subState != state) return false;
        }
        return true;
    }

    private void resetSubStates() {
        for (int i = 0; i < mNumPhones; i++) {
            mSubState[i] = STATE_UNKNOWN;
            mCmdFailed[i] = false;
        }
    }

    private boolean isAnyCmdFailed() {
        boolean result = false;
        for (int i = 0; i < mNumPhones; i++) {
            if (mCmdFailed[i] != false) {
                result = true;
            }
        }
        return result;
    }

    private void updateModemCapInfo(int subId, int stackId, int supportedRatBitMask,
            int voiceDataCap, int maxDataCap) {

        mCurrentStackId[subId] = stackId;
        //Modem Capabilities are stored per StackId.
        mModemCapInfo[mCurrentStackId[subId]] = new ModemCapabilityInfo
                (mCurrentStackId[subId], supportedRatBitMask, voiceDataCap , maxDataCap);
        logd("updateModemCapInfo: ModemCaps[" + subId +
                "]" + mModemCapInfo[mCurrentStackId[subId]]);


    }

    private void parseGetModemCapabilityResponse(byte[] result, int subId) {
        int supportedRatBitMask;
        int stackId;
        int voiceDataCap;
        int maxDataCap;

        if (result.length != GET_MODEM_CAPS_BUFFER_LEN) {
            loge("parseGetModemCapabilityResponse: EXIT!, result length(" + result.length
                    + ") and Expected length(" + GET_MODEM_CAPS_BUFFER_LEN + ") not matching.");
            return;
        }
        logd("parseGetModemCapabilityResponse: buffer = "+IccUtils.bytesToHexString(result));
        ByteBuffer respBuffer = ByteBuffer.wrap(result);
        respBuffer.order(ByteOrder.nativeOrder());

        stackId = respBuffer.get();

        if ( !(stackId >= 0 && stackId < mNumPhones) ) {
            loge("Invalid Index!!!");
            return;
        }
        supportedRatBitMask = respBuffer.getInt();
        voiceDataCap = respBuffer.get();
        maxDataCap = respBuffer.get();

        updateModemCapInfo(subId, stackId, supportedRatBitMask, voiceDataCap, maxDataCap);

    }

    private void syncPreferredNwModeFromDB() {
        for (int i = 0; i < mNumPhones; i++) {
            try {
                mPrefNwMode[i] = MSimTelephonyManager.getIntAtIndex(mContext.getContentResolver(),
                        android.provider.Settings.Global.PREFERRED_NETWORK_MODE, i);
            } catch (SettingNotFoundException snfe) {
                loge("getPreferredNetworkMode: Could not find PREFERRED_NETWORK_MODE!!!");
                mPrefNwMode[i] = Phone.PREFERRED_NT_MODE;
            }
        }
    }

    private boolean isAnyCallsInProgress() {
        boolean isCallInProgress = false;
        for (int i = 0; i < mNumPhones; i++) {
            if (MSimTelephonyManager.getDefault().getCallState(i)
                    != TelephonyManager.CALL_STATE_IDLE) {
                isCallInProgress = true;
                break;
            }
        }
        return isCallInProgress;
    }

    public boolean isStackReady() {
        return mIsStackReady;
    }

    public int getMaxDataAllowed() {
        logd("getMaxDataAllowed");
        List<Integer> unsortedList = new ArrayList<Integer>(mNumPhones);

        for (int i = 0; i < mNumPhones; i++) {
            unsortedList.add(mModemCapInfo[i].getMaxDataCap());
        }
        Collections.sort(unsortedList);

        return unsortedList.get(mNumPhones-1);
    }

    public int getCurrentStackIdForSub(int subId) {
        return mCurrentStackId[subId];
    }

    public int getPrimarySub() {
        for (int i = 0; i < mNumPhones; i++) {
            if (getCurrentStackIdForSub(i) == PRIMARY_STACK_ID) {
                return i;
            }
        }
        return 0;
    }

    public ModemCapabilityInfo getModemRatCapsForSub(int subId) {
        return mModemCapInfo[mCurrentStackId[subId]];
    }

    public int updateStackBinding(int[] prefStackIds, boolean isBootUp, Message msg) {
        boolean isUpdateRequired = false;
        boolean callInProgress = isAnyCallsInProgress();
        boolean isFlexmapDisabled = (SystemProperties.getInt(
                "persist.radio.disable_flexmap", 0) == 1);

        if (callInProgress || mIsPhoneInEcbmMode || (!mIsStackReady && !isBootUp)) {
            loge("updateStackBinding: Calls is progress = " + callInProgress +
                    ", mIsPhoneInEcbmMode = " + mIsPhoneInEcbmMode + ", mIsStackReady = "
                    + mIsStackReady + ". So EXITING!!!");
            return FAILURE;
        }

        for (int i = 0; i < mNumPhones; i++) {
            mPreferredStackId[i] = prefStackIds[i];
        }

        for (int i = 0; i < mNumPhones; i++) {
            if (mPreferredStackId[i] != mCurrentStackId[i]) {
                //if preferred stackId is different from current, bindupdate is required.
                isUpdateRequired = true;
                break;
            }
        }

        if (!isFlexmapDisabled && isUpdateRequired) {
            mIsStackReady = false;
            //Store the msg object , so that result of updateStackbinding can be sent later.
            mUpdateStackMsg = msg;
            //Get Stored prefNwMode for all the subs and send request to RIL after update binding.
            syncPreferredNwModeFromDB();
            if (isBootUp) {
                triggerUnBindingOnAllSubs();
            } else {
                triggerDeactivationOnAllSubs();
            }
        } else {
            loge("updateStackBinding: FlexMap Disabled : " + isFlexmapDisabled);
            //incase of bootup if cross binding is not required send stack ready notification.
            if (isBootUp) notifyStackReady();
            return FAILURE;
        }
        return SUCCESS;
    }

    private void deactivateAllSubscriptions() {
        SubscriptionManager subscriptionManager = SubscriptionManager.getInstance();
        mActiveSubCount = subscriptionManager.getActiveSubscriptionsCount();
        if (mActiveSubCount > 0) {
            mDeactivedSubCount = 0;
            if (!subscriptionManager.deactivateAllSubs()) {
                if (mUpdateStackMsg != null) {
                    sendResponseToTarget(mUpdateStackMsg, RILConstants.GENERIC_FAILURE);
                    mUpdateStackMsg = null;
                }
            }
        } else {
            triggerUnBindingOnAllSubs();
        }
    }

    private void notifyStackReady() {
        logd("notifyStackReady: Stack is READY!!!");
        mIsRecoveryInProgress = false;
        mIsStackReady = true;
        resetSubStates();

        for (int i = 0; i < mNumPhones; i++) {
            //update the current stackIds
            mCurrentStackId[i] = mPreferredStackId[i];
        }

        //notify binding completed to all StackReady registrants.
        //including subscriptionManager which activates available subs on binding complete.
        mStackReadyRegistrants.notifyRegistrants();
    }

    public void registerForStackReady(Handler h, int what, Object obj) {
        Registrant r = new Registrant (h, what, obj);
        if (mIsStackReady) {
            r.notifyRegistrant();
        }
        synchronized (mStackReadyRegistrants) {
            mStackReadyRegistrants.add(r);
        }
    }

    private void notifyModemRatCapabilitiesAvailable() {
           logd("notifyGetRatCapabilitiesDone: Got RAT capabilities for all Stacks!!!");
           mModemRatCapabilitiesAvailable = true;
           mModemRatCapsAvailableRegistrants.notifyRegistrants();
    }

    private void notifyModemDataCapabilitiesAvailable() {
           logd("notifyGetDataCapabilitiesDone");
           mModemDataCapsAvailableRegistrants.notifyRegistrants();
    }

    public void registerForModemRatCapsAvailable(Handler h, int what, Object obj) {
        Registrant r = new Registrant (h, what, obj);
        if (mModemRatCapabilitiesAvailable) {
            r.notifyRegistrant();
        }
        synchronized (mModemRatCapsAvailableRegistrants) {
            mModemRatCapsAvailableRegistrants.add(r);
        }
    }

    public void registerForModemDataCapsUpdate(Handler h, int what, Object obj) {
        Registrant r = new Registrant (h, what, obj);

        synchronized (mModemDataCapsAvailableRegistrants) {
            mModemDataCapsAvailableRegistrants.add(r);
        }
    }

    private void recoverToPrevState() {
        if (mIsRecoveryInProgress) {
            //Already in recovery process and exception occured again.
            //Get stored msg if available and send exception and stop recovery.
            if (mUpdateStackMsg != null) {
                sendResponseToTarget(mUpdateStackMsg, RILConstants.GENERIC_FAILURE);
                mUpdateStackMsg = null;
            }
            mIsRecoveryInProgress = false;
            if(STATE_SET_PREF_MODE == mSubState[0]) {
                //Already recovery in progress, got failure in SetPrefNwmode. We are bailing out.
                //As Set Pref is failed, Binding is completed. so update and notify same.
                notifyStackReady();
            }
            return;
        }

        mIsRecoveryInProgress = true;
        //Binding to Preferred Stack failed, recovery mode: fallback to Current stackIds
        for (int i = 0; i < mNumPhones; i++) {
            mPreferredStackId[i] = mCurrentStackId[i];
        }
        triggerUnBindingOnAllSubs();
    }

    private void sendResponseToTarget(Message response, int responseCode) {
        Exception e = CommandException.fromRilErrno(responseCode);
        AsyncResult.forMessage(response, null, e);
        response.sendToTarget();
    }

    private void logd(String string) {
        Rlog.d(LOG_TAG, string);
    }

    private void loge(String string) {
        Rlog.e(LOG_TAG, string);
    }
}
