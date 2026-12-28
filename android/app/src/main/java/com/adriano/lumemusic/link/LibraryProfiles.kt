package com.adriano.lumemusic.link

/** No bearer or readable activation code is kept in the library index. */
internal fun profileDigest(value:String) = LinkWire.digest(value).joinToString("") { "%02x".format(it) }
internal data class LibraryOwner(val id:String,val promote:String?=null)

internal fun mobileOwner(device:String,code:String,lifetime:Boolean,trial:Boolean):LibraryOwner {
    val trialId=profileDigest("trial|"+device)
    return when {
        lifetime -> LibraryOwner(profileDigest("lifetime|"+code),trialId)
        trial -> LibraryOwner(trialId)
        else -> LibraryOwner(profileDigest("temporary|"+device+"|"+code))
    }
}

/** R1 TVs stored only the device hash for temporary access. Match that exact legacy owner too. */
internal fun tvOwner(access:LumeLinkAccessTransfer,previous:String?,ownerDeviceId:String?,oldCode:String?):LibraryOwner? {
    if(access.deviceId.isBlank())return null
    val device=profileDigest(access.deviceId)
    val code=access.lifetimeCode?.takeIf {it.isNotBlank()}
    val id=code?.let(::profileDigest) ?: device
    if(oldCode!=null && oldCode!=code) return null
    val promotion=previous==device && (ownerDeviceId ?: previous)==device &&
        oldCode==null && access.isLifetime && code!=null
    if(previous!=null && previous!=id && !promotion) return null
    return LibraryOwner(id,if(promotion) device else null)
}

internal fun profileFile(id:String,first:String?,promote:String?,alias:(String)->String?):String {
    if(first==null || id==first || first==promote) return "library_v1.json"
    val source=promote ?: id
    return alias(source) ?: "library_"+source+".json"
}
