/*
 * Copyright (C) 2007 The Android Open Source Project
 * Copyright (c) 2013, The Linux Foundation. All rights reserved.
 * Not a Contribution, Apache license notifications and license are retained
 * for attribution purposes only.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.qualcomm.internal.telephony;

import android.content.Context;
import android.content.Intent;
import android.os.HandlerThread;

import com.android.internal.telephony.cat.CatLog;
import com.android.internal.telephony.cat.CatService;
import com.android.internal.telephony.cat.AppInterface;
import com.android.internal.telephony.cat.CatCmdMessage;
import com.android.internal.telephony.CommandsInterface;
import com.android.internal.telephony.uicc.IccCardStatus.CardState;
import com.android.internal.telephony.uicc.IccFileHandler;
import com.android.internal.telephony.uicc.IccRecords;
import com.android.internal.telephony.uicc.UiccCardApplication;
import com.android.internal.telephony.uicc.UiccCard;
import android.os.Message;
import android.os.AsyncResult;
import com.android.internal.telephony.uicc.IccCardApplicationStatus.AppType;
import com.qrd.plugin.feature_query.FeatureQuery;


/**
 * Class that implements SIM Toolkit Telephony Service. Interacts with the RIL
 * and application.
 *
 * {@hide}
 */
public class MSimCatService extends CatService {

    // Class members
    private HandlerThread mHandlerThread;
    private CardState mCardState = CardState.CARDSTATE_ABSENT;
    private MSimUiccController mUiccController;

    private AppType [] mAppType={AppType.APPTYPE_UNKNOWN,AppType.APPTYPE_UNKNOWN,};
    static final int  CARD_APP_TYPE_UNKNOWN=0;
    static final int  CARD_APP_TYPE_SIM=1;
    static final int  CARD_APP_TYPE_USIM=2;
    static final int  CARD_APP_TYPE_RUIM=3;

    /* For multisim catservice should not be singleton */
    private MSimCatService(CommandsInterface ci, UiccCardApplication ca, IccRecords ir,
            Context context, IccFileHandler fh, MSimUiccCard ic, int slotId) {
        if (ci == null || ca == null || ir == null || context == null || fh == null
                || ic == null) {
            throw new NullPointerException(
                    "Service: Input parameters must not be null");
        }
        mCmdIf = ci;
        mContext = context;
        mSlotId = slotId;
        mHandlerThread = new HandlerThread("Cat Telephony service" + slotId);
        mHandlerThread.start();

        // Get the RilMessagesDecoder for decoding the messages.
        mMsgDecoder = new MSimRilMessageDecoder(this, fh);
        mMsgDecoder.start();

        // Register ril events handling.
        mCmdIf.setOnCatSessionEnd(this, MSG_ID_SESSION_END, null);
        mCmdIf.setOnCatProactiveCmd(this, MSG_ID_PROACTIVE_COMMAND, null);
        mCmdIf.setOnCatEvent(this, MSG_ID_EVENT_NOTIFY, null);
        mCmdIf.setOnCatCallSetUp(this, MSG_ID_CALL_SETUP, null);
        mCmdIf.reportStkServiceIsRunning(null);
        //mCmdIf.setOnSimRefresh(this, MSG_ID_REFRESH, null);

        mIccRecords = ir;
        mUiccApplication = ca;

        // Register for SIM ready event.
        CatLog.d(this, "registerForReady slotid: " + mSlotId + "instance : " + this);
        mUiccApplication.registerForReady(this, MSG_ID_SIM_READY, null);
        mIccRecords.registerForRecordsLoaded(this, MSG_ID_ICC_RECORDS_LOADED, null);
  
        mUiccController = MSimUiccController.getInstance();

        if (mUiccController != null) {
            mUiccController.registerForIccChanged(this, MSG_ID_ICC_CHANGED, null);
        } else {
            CatLog.d(this, "UiccController instance is null");
        }

        // Check if STK application is availalbe
        mStkAppInstalled = isStkAppInstalled();

        CatLog.d(this, "Running CAT service on Slotid: " + mSlotId +
                ". STK app installed:" + mStkAppInstalled);
    }
    
    @Override
    public void dispose() {
        mHandlerThread.quit();
        mHandlerThread = null;
    }

    /**
     * Used for instantiating the Service from the Card.
     *
     * @param ci CommandsInterface object
     * @param context phone app context
     * @param ic Icc card
     * @param slotId to know the index of card
     * @return The only Service object in the system
     */
    public static CatService getInstance(CommandsInterface ci,
            Context context, MSimUiccCard ic, int slotId) {
        UiccCardApplication ca = null;
        IccFileHandler fh = null;
        IccRecords ir = null;
        if (ic != null) {
            /* Since Cat is not tied to any application, but rather is Uicc application
             * in itself - just get first FileHandler and IccRecords object
             */
            ca = ic.getApplicationIndex(0);
            if (ca != null) {
                fh = ca.getIccFileHandler();
                ir = ca.getIccRecords();
            }
        }

        if (ci == null || ca == null || ir == null || context == null || fh == null
                || ic == null) {
            return null;
        }

        return new MSimCatService(ci, ca, ir, context, fh, ic, slotId);
    }

    @Override
    public void handleMessage(Message msg) {

        CatLog.d(this, msg.what + "arrived on slotid: "+ mSlotId);
        switch (msg.what) {
        case MSG_ID_ICC_CHANGED:
            CatLog.d(this, "MSG_ID_ICC_CHANGED");
            handleIccChanged((AsyncResult) msg.obj);
            break;
        default:
            super.handleMessage(msg);
        }
    }

    public void update(CommandsInterface ci,
            Context context, MSimUiccCard ic) {
        UiccCardApplication ca = null;
        IccRecords ir = null;

        if (ic != null) {
            /* Since Cat is not tied to any application, but rather is Uicc application
             * in itself - just get first FileHandler and IccRecords object
             */
            ca = ic.getApplicationIndex(0);
            if (ca != null) {
                ir = ca.getIccRecords();
            }
        }

        synchronized (sInstanceLock) {
            if ((ir != null) && (mIccRecords != ir)) {
                if (mIccRecords != null) {
                    mIccRecords.unregisterForRecordsLoaded(this);
                }

                if (mUiccApplication != null) {
                    CatLog.d(this, "unregisterForReady slotid: " + mSlotId + "instance : " + this);
                    mUiccApplication.unregisterForReady(this);
                }
                CatLog.d(this,
                        "Reinitialize the Service with SIMRecords and UiccCardApplication");
                mIccRecords = ir;
                mUiccApplication = ca;

                // re-Register for SIM ready event.
                mIccRecords.registerForRecordsLoaded(this, MSG_ID_ICC_RECORDS_LOADED, null);
                CatLog.d(this, "registerForReady slotid: " + mSlotId + "instance : " + this);
                mUiccApplication.registerForReady(this, MSG_ID_SIM_READY, null);

                if (ca != null) {
                    mAppType[mSlotId]=ca.getType();
                    CatLog.d(this, "updateIccAvailability() mAppType[ "+mSlotId+" ]= "+mAppType[mSlotId]);
                } else {
                    CatLog.d(this, "UiccApplication is null");
                }

            }
        }
    }

    @Override
    protected void broadcastCatCmdIntent(CatCmdMessage cmdMsg) {
        Intent intent = new Intent(AppInterface.CAT_CMD_ACTION);
        intent.putExtra("STK CMD", cmdMsg);
        intent.putExtra("SLOT_ID", mSlotId);
         if(FeatureQuery.FEATURE_USE_CU_USAT_STK_STYLE)
         {
             if(mAppType[mSlotId]==AppType.APPTYPE_UNKNOWN)
             {
                 if (mUiccApplication != null) {
                     mAppType[mSlotId]=mUiccApplication.getType();
                     CatLog.d(this, " broadcastCatCmdIntent mAppType[ "+mSlotId+" ]= "+mAppType[mSlotId]);
                 } else {
                     CatLog.d(this, "broadcastCatCmdIntent UiccApplication is null");
                 }
             }
             if(mAppType[mSlotId]==AppType.APPTYPE_SIM)
             {
                 intent.putExtra("CARD_TYPE",CARD_APP_TYPE_SIM);
             }
             else if(mAppType[mSlotId]==AppType.APPTYPE_USIM)
             {
                 intent.putExtra("CARD_TYPE", CARD_APP_TYPE_USIM);
             }
             else
             {
                 intent.putExtra("CARD_TYPE",CARD_APP_TYPE_UNKNOWN);
             }
         }
        CatLog.d(this, "Sending CmdMsg: "+cmdMsg+ " on slotid: "+ mSlotId);
        CatLog.d(this,  "mIccRecords.getCardApplication().getType() "+mAppType[mSlotId]);
        CatLog.d(this, "Sending CmdMsg1: " + cmdMsg+ " on slotid:" + mSlotId);
        mContext.sendBroadcast(intent);
    }
    /**
     * Handles RIL_UNSOL_STK_SESSION_END unsolicited command from RIL.
     *
     */
    @Override
    protected void handleSessionEnd() {
        CatLog.d(this, "SESSION END on "+ mSlotId);
        mCurrntCmd = mMenuCmd;
        Intent intent = new Intent(AppInterface.CAT_SESSION_END_ACTION);

         if(FeatureQuery.FEATURE_USE_CU_USAT_STK_STYLE)
         {
             if(mAppType[mSlotId]==AppType.APPTYPE_SIM)
             {
                 intent.putExtra("CARD_TYPE",CARD_APP_TYPE_SIM);
             }
             else if(mAppType[mSlotId]==AppType.APPTYPE_USIM)
             {
                 intent.putExtra("CARD_TYPE", CARD_APP_TYPE_USIM);
             }
             else
             {
                 intent.putExtra("CARD_TYPE",CARD_APP_TYPE_UNKNOWN);
             }
         }

        intent.putExtra("SLOT_ID", mSlotId);
        mContext.sendBroadcast(intent);
    }

    /**
     * Process the ICC_CHANGED notification.
     */
    private void handleIccChanged(AsyncResult ar) {

        CatLog.d(this,"handleIccChanged: ENTER1");

        if ((ar.exception == null) && (ar.result != null)) {
            CardState newState = CardState.CARDSTATE_ABSENT;
            if(null == mUiccController) {
                return;
            }
            Integer cardIndex = (Integer) ar.result;

            if(mSlotId!=cardIndex){
                CatLog.d(this,"mSlotId=" + mSlotId +", cardIndex = "+cardIndex);
                return;
            }

            UiccCard newCard = mUiccController.getUiccCards()[cardIndex];
            if (newCard != null) {
                newState = newCard.getCardState();
            }

            CardState oldState = mCardState;
            mCardState = newState;
            CatLog.d(this,"New Card State = " + newState + " " + "Old Card State = " + oldState +", index = "+cardIndex);
 
            if (oldState == CardState.CARDSTATE_PRESENT &&
                    newState != CardState.CARDSTATE_PRESENT) {
                broadcastCardStateAndIccRefreshResp(newState, null);
            }
    }
 }
}
