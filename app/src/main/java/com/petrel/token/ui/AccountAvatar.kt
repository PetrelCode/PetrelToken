package com.petrel.token.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.petrel.token.data.LoginAccountEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** 头像解码结果只放内存，磁盘缓存交给 OkHttp（头像带一年 Cache-Control） */
private val avatarMemory = LruCache<String, ImageBitmap>(24)

/**
 * 账号头像。
 *
 * 头像是 ByteDance passport 的公开 CDN 图，不需要 Cookie，只要带 Referer/UA；
 * 没有头像（CodeBuddy / WorkBuddy 目前拿不到）时退回品牌图标，保证列表不空洞。
 */
@Composable
internal fun AccountAvatar(account: LoginAccountEntity, size: Dp = 30.dp) =
    AccountAvatar(account.provider, account.avatarUrl, size)

@Composable
internal fun AccountAvatar(provider: String, avatarUrl: String, size: Dp = 30.dp) {
    val ctx = LocalContext.current
    val url = avatarUrl
    val bitmap by produceState(
        initialValue = url.takeIf { it.isNotBlank() }?.let { avatarMemory.get(it) },
        key1 = url,
    ) {
        if (url.isBlank() || avatarMemory.get(url) != null) return@produceState
        val loaded = withContext(Dispatchers.IO) { AvatarHttp.load(ctx, url) }
        if (loaded != null) {
            avatarMemory.put(url, loaded)
            value = loaded
        }
    }

    val image = bitmap
    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(CircleShape),
        )
    } else {
        BrandIcon(provider, size = size)
    }
}

private object AvatarHttp {

    @Volatile
    private var client: OkHttpClient? = null

    private fun of(context: android.content.Context): OkHttpClient =
        client ?: synchronized(this) {
            client ?: OkHttpClient.Builder()
                .cache(Cache(File(context.applicationContext.cacheDir, "avatars"), 5L * 1024 * 1024))
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
                .also { client = it }
        }

    fun load(context: android.content.Context, url: String): ImageBitmap? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("Referer", "https://www.trae.cn/")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/156.0.0.0 Safari/537.36 Edg/156.0.0.0")
            .build()
        of(context).newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }.getOrNull()
}
