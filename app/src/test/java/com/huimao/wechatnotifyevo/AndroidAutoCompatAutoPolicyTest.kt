package com.huimao.wechatnotifyevo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidAutoCompatAutoPolicyTest {
    @Test fun enablesOnlyForConnectedCarModes() {
        assertEquals(true, AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(AndroidAutoConnectionType.PROJECTION))
        assertEquals(true, AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(AndroidAutoConnectionType.NATIVE))
        assertEquals(false, AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(AndroidAutoConnectionType.NOT_CONNECTED))
        assertNull(AndroidAutoCompatAutoPolicy.simulatedActionsEnabled(AndroidAutoConnectionType.UNKNOWN))
    }
}
