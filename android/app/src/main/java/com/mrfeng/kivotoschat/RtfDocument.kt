package com.mrfeng.kivotoschat

/** Read a bounded basic RTF text subset; no object, field or picture execution. */
internal fun rtfDocumentText(raw:String):String{
    require(raw.trimStart().startsWith("{\\rtf")){"不是有效RTF文档。"}
    data class State(val skip:Boolean=false,val uc:Int=1)
    val stack=mutableListOf<State>();var state=State();var i=0;val out=StringBuilder()
    val cp=Regex("\\\\ansicpg([0-9]+)").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 1252
    val charset=when(cp){65001->Charsets.UTF_8;936->java.nio.charset.Charset.forName("GBK");950->java.nio.charset.Charset.forName("Big5");else->runCatching{java.nio.charset.Charset.forName("windows-$cp")}.getOrElse{java.nio.charset.Charset.forName("windows-1252")}}
    val excluded=setOf("fonttbl","colortbl","stylesheet","info","pict","object","objdata","fldinst","header","footer","headerl","headerr","footerl","footerr","filetbl","datastore","xmlopen","xmlattrname","xmlattrvalue")
    while(i<raw.length){val c=raw[i++]
        when(c){
            '{'->{require(stack.size<128){"RTF嵌套过深。"};stack+=state.copy()}
            '}'->{require(stack.isNotEmpty()){ "RTF分组不完整。"};state=stack.removeAt(stack.lastIndex)}
            '\\'->{require(i<raw.length){"RTF控制符不完整。"};val first=raw[i++]
                when{
                    first in setOf('\\','{','}')->if(!state.skip)out.append(first)
                    first=='*'->state=state.copy(skip=true)
                    first=='\''->{val bytes=java.io.ByteArrayOutputStream();i-=2
                        require(i+3<raw.length){"RTF字节编码不完整。"}
                        while(i+3<raw.length&&raw[i]=='\\'&&raw[i+1]=='\''){val v=raw.substring(i+2,i+4).toIntOrNull(16) ?: error("RTF字节编码无效");bytes.write(v);i+=4}
                        if(!state.skip)out.append(charset.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())))
                    }
                    first.isLetter()->{val start=i-1;while(i<raw.length&&raw[i].isLetter())i++;val word=raw.substring(start,i)
                        val begin=i;if(i<raw.length&&raw[i]=='-')i++;while(i<raw.length&&raw[i].isDigit())i++;val number=raw.substring(begin,i).toIntOrNull();if(i<raw.length&&raw[i]==' ')i++
                        if(word in excluded)state=state.copy(skip=true)
                        when(word){
                            "bin"->{require(number!=null&&number>=0&&number<=raw.length-i);i+=number}
                            "uc"->{require(number in 0..16);state=state.copy(uc=number!!)}
                            "u"->{require(number!=null&&number in -32768..65535);if(!state.skip)out.append((number!! and 0xffff).toChar())
                                repeat(state.uc){if(i<raw.length&&raw[i] !in setOf('{','}')){if(raw.startsWith("\\'",i)){require(i+4<=raw.length);i+=4}else if(raw[i]=='\\'&&i+1<raw.length){i+=2}else i++}}
                            }
                            "par","line","row"->if(!state.skip)out.append('\n')
                            "tab","cell"->if(!state.skip)out.append('\t')
                            "emdash"->if(!state.skip)out.append('—')
                            "endash"->if(!state.skip)out.append('–')
                            "bullet"->if(!state.skip)out.append('•')
                        }
                    }
                    first=='~'->if(!state.skip)out.append(' ')
                }
            }
            '\r','\n'->Unit
            else->if(!state.skip)out.append(c)
        }
    }
    require(stack.isEmpty()){ "RTF分组没有闭合。"}
    return out.toString().trim().also{require(it.isNotBlank()){ "RTF没有可提取文字。"}}
}
