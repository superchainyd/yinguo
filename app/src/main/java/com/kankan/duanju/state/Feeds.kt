package com.kankan.duanju.state

import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kankan.duanju.data.CoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class Page<T>(val items: List<T>, val cursor: String, val hasMore: Boolean)

/** 一个可以往下翻的列表。同一编号只留一条，接口翻页会重复给。 */
@Stable
class Feed<T : Any>(
    private val scope: CoroutineScope,
    private val id: (T) -> String,
    initial: List<T> = emptyList(),
    private val load: suspend (cursor: String) -> Page<T>,
) {
    val items = mutableStateListOf<T>().apply { addAll(initial.distinctBy(id)) }
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var needsLogin by mutableStateOf(false); private set
    /** 抖音翻到第几条，切走再回来接着看。 */
    var index by mutableIntStateOf(0)

    /** 这次打开后取到的第一页，留给下次打开先显示。 */
    var newest by mutableStateOf<List<T>>(emptyList()); private set

    private var cursor = ""
    private var hasMore = true
    private var fresh = false
    private var job: Job? = null

    /** 屏上已经有上次存下的内容时，新内容接在后面，不替换：正要点的卡片不能换成别的。 */
    fun ensure() { if (!fresh && !loading) fetch(replace = items.isEmpty()) }

    fun refresh() {
        job?.cancel()
        cursor = ""
        hasMore = true
        fetch(replace = true)
    }

    fun more() { if (!loading && hasMore && fresh && error == null) fetch(replace = false) }

    private fun fetch(replace: Boolean) {
        loading = true
        error = null
        needsLogin = false
        job = scope.launch {
            try {
                val page = load(cursor)
                if (replace) { items.clear(); index = 0 }
                val seen = items.mapTo(HashSet(), id)
                items.addAll(page.items.filter { seen.add(id(it)) })
                if (cursor.isEmpty() && (replace || !fresh)) newest = page.items
                cursor = page.cursor
                hasMore = page.hasMore
                fresh = true
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Feed", "列表加载失败", e)
                loading = false
                needsLogin = (e as? CoreException)?.needsLogin == true
                error = if (needsLogin) "登录后才能看这里" else "没有加载出来，检查一下网络"
            }
        }
    }
}
