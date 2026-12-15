package com.hawkfranklin.aura.hotspot

import android.content.Context
import com.google.gson.Gson
import com.hawkfranklin.aura.data.*
import java.io.File

data class SharedModel(val entry: AllowedModel) {
  val id = entry.modelFile.removeSuffix(".litertlm")
  val name = entry.name
  val budget = entry.defaultConfig.maxTokens ?: 1024

  fun verified(context: Context): Model {
    val model = entry.toModel().apply { preProcess() }
    val root = requireNotNull(context.getExternalFilesDir(null)).canonicalFile
    val file = File(model.getPath(context)).canonicalFile
    require(
      file.path.startsWith(root.path + File.separator) &&
        file.isFile &&
        file.name == entry.modelFile &&
        file.length() == entry.sizeInBytes &&
        file.canRead()
    )
    return model
  }

  companion object {
    fun installed(context: Context): List<SharedModel> {
      val catalog =
        context.assets.open("model_allowlist.json").bufferedReader().use {
          Gson().fromJson(it, ModelAllowlist::class.java)
        }
      val entries =
        catalog.models
          .filter {
            it.disabled != true &&
              BuiltInTaskId.LLM_CHAT in it.taskTypes &&
              it.modelFile.endsWith(".litertlm")
          }
          .map(::SharedModel)
      return entries.filter { item ->
        entries.count { it.id == item.id } == 1 && runCatching { item.verified(context) }.isSuccess
      }
    }
  }
}
