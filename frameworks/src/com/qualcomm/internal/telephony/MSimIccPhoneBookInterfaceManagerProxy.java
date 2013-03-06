/*
 * Copyright (C) 2008 The Android Open Source Project
 * Copyright (c) 2011-12, The Linux Foundation. All rights reserved.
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

import android.content.ContentValues;
import android.os.ServiceManager;
import android.os.RemoteException;
import android.util.Log;

import com.android.internal.telephony.IccPhoneBookInterfaceManagerProxy;
import com.android.internal.telephony.Phone;
import com.android.internal.telephony.msim.IIccPhoneBookMSim;
import com.android.internal.telephony.uicc.AdnRecord;

import java.lang.NullPointerException;
import java.lang.ArrayIndexOutOfBoundsException;
import java.util.List;
import java.util.HashMap;

public class MSimIccPhoneBookInterfaceManagerProxy extends IIccPhoneBookMSim.Stub {
    private static final String TAG = "MSimIccPbkIntMngProxy";
    private Phone[] mPhone;

    /* only one MSimIccPhonBookInterfaceManagerProxy exists */
    public MSimIccPhoneBookInterfaceManagerProxy(Phone[] phone) {
        if (ServiceManager.getService("simphonebook_msim") == null) {
               ServiceManager.addService("simphonebook_msim", this);
        }
        mPhone = phone;
    }

    public boolean
    updateAdnRecordsInEfBySearch(int efid, String oldTag, String oldPhoneNumber, String newTag,
            String newPhoneNumber, String pin2,
            int subscription) throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.updateAdnRecordsInEfBySearch(efid, oldTag,
                    oldPhoneNumber, newTag, newPhoneNumber, pin2);
        } else {
            Log.e(TAG,"updateAdnRecordsInEfBySearch iccPbkIntMgrProxy is" +
                      " null for Subscription:"+subscription);
            return false;
        }
    }

    public boolean
    updateAdnRecordsInEfBySearchOnSubscription(int efid, ContentValues values,
            String pin2, int subscription) throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.updateAdnRecordsInEfBySearch(efid, values, pin2);
        } else {
            Log.e(TAG,"updateAdnRecordsInEfBySearchOnSubscription iccPbkIntMgrProxy is" +
                      " null for Subscription:"+subscription);
            return false;
        }
    }

    public boolean
    updateAdnRecordsInEfByIndex(int efid, String newTag, String newPhoneNumber,
            int index, String pin2, int subscription) throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.updateAdnRecordsInEfByIndex(efid, newTag,
                    newPhoneNumber, index, pin2);
        } else {
            Log.e(TAG,"updateAdnRecordsInEfByIndex iccPbkIntMgrProxy is" +
                      " null for Subscription:"+subscription);
            return false;
        }
    }

    public int[]
    getAdnRecordsSize(int efid, int subscription) throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.getAdnRecordsSize(efid);
        } else {
            Log.e(TAG,"getAdnRecordsSize iccPbkIntMgrProxy is" +
                      " null for Subscription:"+subscription);
            return null;
        }
    }

    public List<AdnRecord> getAdnRecordsInEf(int efid, int subscription)
           throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.getAdnRecordsInEf(efid);
        } else {
            Log.e(TAG,"getAdnRecordsInEf iccPbkIntMgrProxy is" +
                      "null for Subscription:"+subscription);
            return null;
        }
    }

    /**
     * get phone book interface manager proxy object based on subscription.
     **/
    private IccPhoneBookInterfaceManagerProxy
    getIccPhoneBookInterfaceManagerProxy(int subscription) {
        try {
            return ((MSimPhoneProxy)mPhone[subscription]).getIccPhoneBookInterfaceManagerProxy();
        } catch (NullPointerException e) {
            Log.e(TAG, "Exception is :"+e.toString()+" For subscription :"+subscription );
            e.printStackTrace(); //To print stack trace
            return null;
        } catch (ArrayIndexOutOfBoundsException e) {
            Log.e(TAG, "Exception is :"+e.toString()+" For subscription :"+subscription );
            e.printStackTrace();
            return null;
        }
    }

    private int getDefaultSubscription() {
        return MSimPhoneFactory.getDefaultSubscription();
    }
    
    //Interface add for usim phonebook start
    public int getSpareAnrCount(int subscription)  throws android.os.RemoteException  {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                         getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.getSpareAnrCount();
        } else {
            Log.e(TAG,"getAdnRecordsInEfOnSubscription iccPbkIntMgrProxy is" +
                      "null for Subscription:"+subscription);
            return 0;
        }
    }
    
    public int getSpareEmailCount(int subscription) throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.getSpareEmailCount();
        } else {
            Log.e(TAG,"getAdnRecordsInEfOnSubscription iccPbkIntMgrProxy is" +
                      "null for Subscription:"+subscription);
            return 0;
        }
    }

    public boolean updateUsimAdnRecordsInEfByIndex(int sub,int efid, String newTag,
            String newPhoneNumber, String[] anrNumbers, String[] emails, int index,
            String pin2) {
        try {
            return updateUsimAdnRecordsInEfByIndexOnSubscription(efid,newTag,newPhoneNumber,anrNumbers,emails,index,pin2,sub);
        } catch(RemoteException ex){
            return false;
        }
    }
    
    public boolean updateUsimAdnRecordsInEfByIndexOnSubscription(int efid, String newTag,
            String newPhoneNumber, String[] anrNumbers, String[] emails, int index, String pin2,int subscription) throws android.os.RemoteException {

        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.updateUsimAdnRecordsInEfByIndex(efid,
                newTag, newPhoneNumber, anrNumbers, emails, index, pin2);
        } else {
            Log.e(TAG,"updateUsimAdnRecordsInEfByIndexOnSubscription iccPbkIntMgrProxy is" +
                      " null for Subscription:"+subscription);
            return false;
        }
    }
    
    public void setUimLoaderStatus(int subscription,int state)  throws android.os.RemoteException {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
             iccPbkIntMgrProxy.setUimLoaderStatus(state);
        } else {
            Log.e(TAG,"getAdnRecordsInEfOnSubscription iccPbkIntMgrProxy is" +
                      "null for Subscription:"+subscription);
            
        }
    }
    
    public int getUimLoaderStatus(int subscription)  throws android.os.RemoteException  {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.getUimLoaderStatus();
        } else {
            Log.e(TAG,"getAdnRecordsInEfOnSubscription iccPbkIntMgrProxy is" +
                      "null for Subscription:"+subscription);
            return 0;
        }
    }
    
    public int getAdnCount(int subscription) throws android.os.RemoteException  {
        IccPhoneBookInterfaceManagerProxy iccPbkIntMgrProxy =
                             getIccPhoneBookInterfaceManagerProxy(subscription);
        if (iccPbkIntMgrProxy != null) {
            return iccPbkIntMgrProxy.getAdnCount();
        } else {
            Log.e(TAG,"getAdnRecordsInEfOnSubscription iccPbkIntMgrProxy is" +
                      "null for Subscription:"+subscription);
            return 0;
        }
    }
    //Interface add for usim phonebook end
}
