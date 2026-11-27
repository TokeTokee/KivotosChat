package com.mrfeng.kivotoschat
import org.junit.Assert.*
import org.junit.Test
class PythonWorkshopTest {
    @Test fun outputNamesRejectPathsAndPrograms(){
        listOf("../x.png","C:\\private.txt","x.svg","x.exe","CON.txt","x.png.js").forEach{assertFalse(it,validWorkshopName(it))}
        listOf("曲线图.png","数据-1.csv","结果.docx").forEach{assertTrue(it,validWorkshopName(it))}
    }
    @Test fun pairingCommandHasOnlyHttpsAndShortLivedCode(){
        val command=workshopPairCommand("https://example.com","abcdefghijklmnop")
        assertTrue(command.contains(".\\connect-host.ps1"));assertTrue(command.contains("abcdefghijklmnop"));assertFalse(command.contains("Bearer"))
    }
    @Test fun pairingCommandRejectsInjectedArgumentsAndRemotePaths(){
        listOf("http://example.com","https://example.com/private","https://user@example.com","https://example.com/?x=1").forEach{url->try{workshopPairCommand(url,"abcdefghijklmnop");fail(url)}catch(_:IllegalArgumentException){}}
        try{workshopPairCommand("https://example.com","bad\";code");fail()}catch(_:IllegalArgumentException){}
    }
    @Test fun unconfirmedExecutionIsNotLabelledComplete(){
        assertTrue(workshopJobLabel("unknown").contains("不会自动重做"));assertFalse(workshopJobLabel("queued").contains("已生成"));assertTrue(workshopJobLabel("complete").contains("已生成"))
    }
}
