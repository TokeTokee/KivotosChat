package com.mrfeng.kivotoschat

internal fun chatMessageAvatar(c:Conversation,m:ChatMessage):String {
    if (isFileAssistantReceipt(m)) return m.avatarId.ifBlank{fileActor(c,id=m.speakerId).avatarId}
    if(c.interaction.kind=="world"&&m.detail.startsWith("interaction:"))return m.avatarId.ifBlank{c.interaction.actors.firstOrNull{it.id==m.speakerId}?.avatarId.orEmpty()}
    if(c.members.isEmpty())return c.avatarId
    if(m.detail.startsWith("mobile-tool:")||m.speaker.isBlank())return c.avatarId
    return m.avatarId.ifBlank {c.members.filter{it.name==m.speaker}.singleOrNull()?.avatarId.orEmpty()}
}
