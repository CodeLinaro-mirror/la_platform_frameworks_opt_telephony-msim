/*
 * Copyright (c) 2012, The Linux Foundation. All rights reserved.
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

package com.qualcomm.internal.telephony;

import static android.Manifest.permission.READ_PHONE_STATE;
import android.app.ActivityManagerNative;
import android.content.Context;
import android.content.Intent;
import android.os.AsyncResult;
import android.os.Message;
import android.os.UserHandle;
import android.util.Log;
import android.telephony.MSimTelephonyManager;
import android.telephony.ServiceState;

import com.android.internal.telephony.CommandsInterface;
import com.android.internal.telephony.MccTable;
import com.android.internal.telephony.MSimConstants;
import com.android.internal.telephony.MSimTelephonyProperties;
import com.android.internal.telephony.Phone;
import com.android.internal.telephony.TelephonyIntents;
import com.android.internal.telephony.uicc.IccCardProxy;
import com.android.internal.telephony.uicc.IccRecords;
import com.android.internal.telephony.IccCardConstants;
import com.android.internal.telephony.IccCardConstants.State;
import com.android.internal.telephony.uicc.IccCardApplicationStatus.AppType;
import com.android.internal.telephony.uicc.IccCardStatus.CardState;
import com.android.internal.telephony.uicc.SIMRecords;
import com.android.internal.telephony.uicc.UiccCard;
import com.android.internal.telephony.uicc.UiccController;
import com.android.internal.telephony.uicc.UiccCardApplication;
import com.android.internal.telephony.PhoneConstants;

import static com.android.internal.telephony.TelephonyProperties.PROPERTY_ICC_OPERATOR_ALPHA;
import static com.android.internal.telephony.TelephonyProperties.PROPERTY_ICC_OPERATOR_NUMERIC;
import static com.android.internal.telephony.TelephonyProperties.PROPERTY_APN_SIM_OPERATOR_NUMERIC;
import static com.android.internal.telephony.TelephonyProperties.PROPERTY_ICC_OPERATOR_ISO_COUNTRY;
import static com.android.internal.telephony.TelephonyProperties.PROPERTY_SIM_STATE;

public class MSimIccCardProxy extends IccCardProxy {
    private static final String LOG_TAG = "RIL_MSimIccCardProxy";
    private static final boolean DBG = true;

    private static final int EVENT_ICC_RECORD_EVENTS = 500;
    private static final int EVENT_SUBSCRIPTION_ACTIVATED = 501;
    private static final int EVENT_SUBSCRIPTION_DEACTIVATED = 502;

    private Integer mCardIndex = null;
    private Subscription mSubscriptionData = null;

    public MSimIccCardProxy(Context context, CommandsInterface ci, int cardIndex) {
        super(context, ci);

        mCardIndex = cardIndex;

        //TODO: Card index and subscription are same???
        SubscriptionManager subMgr = SubscriptionManager.getInstance();
        subMgr.registerForSubscriptionActivated(mCardIndex,
                this, EVENT_SUBSCRIPTION_ACTIVATED, null);
        subMgr.registerForSubscriptionDeactivated(mCardIndex,
                this, EVENT_SUBSCRIPTION_DEACTIVATED, null);

        resetProperties();
        setExternalState(State.NOT_READY, false);
    }

    @Override
    public void dispose() {
        super.dispose();
        resetProperties();
    }

    /*
    * The card application that the external world sees will be based on the
    * voice radio technology only!
    */
    @Override
    public void setVoiceRadioTech(int radioTech) {
        synchronized (mLock) {
            if (DBG) {
                log("Setting radio tech " + ServiceState.rilRadioTechnologyToString(radioTech));
            }
            if (ServiceState.isGsm(radioTech)) {
                mCurrentAppType = UiccController.APP_FAM_3GPP;
            } else if (ServiceState.isCdma(radioTech)){
                mCurrentAppType = UiccController.APP_FAM_3GPP2;
            } else {
                //Do not consider UNKNOWN radiotech for MultiSIM cases.
                return;
            }
            updateQuietMode();
        }
    }

    @Override
    public void handleMessage(Message msg) {
        switch (msg.what) {
            case EVENT_SUBSCRIPTION_ACTIVATED:
                log("EVENT_SUBSCRIPTION_ACTIVATED");
                onSubscriptionActivated();
                break;

            case EVENT_SUBSCRIPTION_DEACTIVATED:
                log("EVENT_SUBSCRIPTION_DEACTIVATED");
                onSubscriptionDeactivated();
                break;

            case EVENT_RECORDS_LOADED:
                if (mIccRecords != null) {
                    String operator = mIccRecords.getOperatorNumeric();
                    int sub = mCardIndex;

                    log("operator = " + operator + " SUB = " + sub);

                    if (operator != null) {
                        MSimTelephonyManager.setTelephonyProperty(
                                PROPERTY_ICC_OPERATOR_NUMERIC, sub, operator);
                        if (mCurrentAppType == UiccController.APP_FAM_3GPP) {
                            MSimTelephonyManager.setTelephonyProperty(
                                    PROPERTY_APN_SIM_OPERATOR_NUMERIC, sub, operator);
                        }
                        String countryCode = operator.substring(0,3);
                        if (countryCode != null) {
                            MSimTelephonyManager.setTelephonyProperty(
                                    PROPERTY_ICC_OPERATOR_ISO_COUNTRY, sub,
                                    MccTable.countryCodeForMcc(Integer.parseInt(countryCode)));
                        } else {
                            loge("EVENT_RECORDS_LOADED Country code is null");
                        }
                    } else {
                        loge("EVENT_RECORDS_LOADED Operator name is null");
                    }
                }
                broadcastIccStateChangedIntent(IccCardConstants.INTENT_VALUE_ICC_LOADED, null);
                break;

            case EVENT_ICC_RECORD_EVENTS:
                if ((mCurrentAppType == UiccController.APP_FAM_3GPP) && (mIccRecords != null)) {
                    int sub = mCardIndex;
                    AsyncResult ar = (AsyncResult)msg.obj;
                    int eventCode = (Integer) ar.result;
                    if (eventCode == SIMRecords.EVENT_SPN) {
                        MSimTelephonyManager.setTelephonyProperty(
                                PROPERTY_ICC_OPERATOR_ALPHA, sub,
                                mIccRecords.getServiceProviderName());
                    }
                }
                break;

            default:
                super.handleMessage(msg);
        }
    }

    private void onSubscriptionActivated() {
        SubscriptionManager subMgr = SubscriptionManager.getInstance();
        mSubscriptionData = subMgr.getCurrentSubscription(mCardIndex);

        resetProperties();
        updateIccAvailability();
        updateStateProperty();
    }

    private void onSubscriptionDeactivated() {
        resetProperties();
        mSubscriptionData = null;
        updateIccAvailability();
        updateStateProperty();
    }


    @Override
    protected void updateIccAvailability() {
        synchronized (mLock) {
            UiccCard newCard = ((MSimUiccController) mUiccController).getUiccCard(mCardIndex);
            CardState state = CardState.CARDSTATE_ABSENT;
            UiccCardApplication newApp = null;
            IccRecords newRecords = null;
            if (newCard != null) {
                state = newCard.getCardState();
                log("Card State = " + state);
                newApp = newCard.getApplication(mCurrentAppType);
                if (newApp != null) {
                    newRecords = newApp.getIccRecords();
                }
            }

            if (mIccRecords != newRecords || mUiccApplication != newApp || mUiccCard != newCard) {
                if (DBG) log("Icc changed. Reregestering.");
                unregisterUiccCardEvents();
                mUiccCard = newCard;
                mUiccApplication = newApp;
                mIccRecords = newRecords;
                registerUiccCardEvents();
            }

            updateExternalState();
        }
    }

    protected void updateExternalState() {
        // when sub deactivated, add deactivated state
        if (MSimTelephonyManager.getDefault().isMultiSimEnabled() && mUiccApplication == null &&
                mUiccCard != null && mUiccCard.getCardState() == CardState.CARDSTATE_PRESENT) {
            setExternalState(State.DEACTIVATED);
            return;
        }
        super.updateExternalState();
    }

    protected String getIccStateIntentString(State state) {
        switch (state) {
            case DEACTIVATED:
                return IccCardConstants.INTENT_VALUE_ICC_DEACTIVATED;
            default:
                return super.getIccStateIntentString(state);
        }
    }

    void resetProperties() {
        if (mCurrentAppType == UiccController.APP_FAM_3GPP) {
            MSimTelephonyManager.setTelephonyProperty(
                    PROPERTY_APN_SIM_OPERATOR_NUMERIC, mCardIndex, "");
            MSimTelephonyManager.setTelephonyProperty(
                    PROPERTY_ICC_OPERATOR_NUMERIC, mCardIndex, "");
            MSimTelephonyManager.setTelephonyProperty(
                    PROPERTY_ICC_OPERATOR_ISO_COUNTRY, mCardIndex, "");
            MSimTelephonyManager.setTelephonyProperty(
                    PROPERTY_ICC_OPERATOR_ALPHA, mCardIndex, "");
         }
         MSimTelephonyManager.setTelephonyProperty(MSimTelephonyProperties.PROPERTY_ICC_APP_TYPE,
                 mCardIndex,"");
    }

    private void updateStateProperty() {
        if (mSubscriptionData != null) {
            MSimTelephonyManager.setTelephonyProperty
                (PROPERTY_SIM_STATE, mSubscriptionData.subId, getState().toString());
        }
        if(mUiccApplication != null) {
           MSimTelephonyManager.setTelephonyProperty(MSimTelephonyProperties.PROPERTY_ICC_APP_TYPE,
                    mCardIndex, getCardType(mUiccApplication));
        }
    }

    private String getCardType(UiccCardApplication app) {
        switch (app.getType()) {
            case APPTYPE_UNKNOWN:
                return "UNKNOWN";
            case APPTYPE_SIM:
                return "SIM";
            case APPTYPE_USIM:
                return "USIM";
            case APPTYPE_RUIM:
                return "RUIM";
            case APPTYPE_CSIM:
                return "CSIM";
            case APPTYPE_ISIM:
                return "ISIM";
            default:
                return "UNKNOWN";
        }
    }
    @Override
    protected void registerUiccCardEvents() {
        super.registerUiccCardEvents();
        if (mIccRecords != null) {
            mIccRecords.registerForRecordsEvents(this, EVENT_ICC_RECORD_EVENTS, null);
        }
    }

    @Override
    protected void unregisterUiccCardEvents() {
        super.unregisterUiccCardEvents();
        if (mIccRecords != null) mIccRecords.unregisterForRecordsEvents(this);
    }

    @Override
    public void broadcastIccStateChangedIntent(String value, String reason) {
        synchronized (mLock) {
            if (mCardIndex == null) {
                loge("broadcastIccStateChangedIntent: Card Index is not set; Return!!");
                return;
            }

            int subId = mCardIndex;
            if (mQuietMode) {
                log("QuietMode: NOT Broadcasting intent ACTION_SIM_STATE_CHANGED " +  value
                        + " reason " + reason);
                return;
            }

            Intent intent = new Intent(TelephonyIntents.ACTION_SIM_STATE_CHANGED);
            intent.addFlags(Intent.FLAG_RECEIVER_REPLACE_PENDING);
            intent.putExtra(PhoneConstants.PHONE_NAME_KEY, "Phone");
            intent.putExtra(IccCardConstants.INTENT_KEY_ICC_STATE, value);
            intent.putExtra(IccCardConstants.INTENT_KEY_LOCKED_REASON, reason);

            intent.putExtra(MSimConstants.SUBSCRIPTION_KEY, subId);
            log("Broadcasting intent ACTION_SIM_STATE_CHANGED " +  value
                + " reason " + reason + " for subscription : " + subId);
            ActivityManagerNative.broadcastStickyIntent(intent, READ_PHONE_STATE,
                    UserHandle.USER_ALL);
        }
    }

    @Override
    protected void setExternalState(State newState, boolean override) {
        synchronized (mLock) {
            if (mCardIndex == null) {
                loge("setExternalState: Card Index is not set; Return!!");
                return;
            }

            if (!override && newState == mExternalState) {
                return;
            }
            mExternalState = newState;
            MSimTelephonyManager.setTelephonyProperty(PROPERTY_SIM_STATE,
                    mCardIndex, getState().toString());
            broadcastIccStateChangedIntent(getIccStateIntentString(mExternalState),
                    getIccStateReason(mExternalState));
            // TODO: Need to notify registrants for other states as well.
            if ( State.ABSENT == mExternalState) {
                mAbsentRegistrants.notifyRegistrants();
            }
        }
    }

    @Override
    protected void log(String msg) {
        if (DBG) Log.d(LOG_TAG, "[CardIndex:" + mCardIndex + "]" + msg);
    }

    @Override
    protected void loge(String msg) {
        Log.e(LOG_TAG, "[CardIndex:" + mCardIndex + "]" + msg);
    }
}
