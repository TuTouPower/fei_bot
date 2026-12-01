package com.aifei.testapp

import android.content.Intent
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import com.aifei.testapp.databinding.ActivityTestWebBinding

class TestWebActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestWebBinding
    private var fileCallback: ValueCallback<Array<android.net.Uri>>? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        )
        fileCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestWebBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.webView.settings.javaScriptEnabled = true
        binding.webView.settings.domStorageEnabled = true
        binding.webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                binding.tvWebStatus.text = "网页已加载：${url.orEmpty()}"
            }
        }
        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<android.net.Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                if (params != null) {
                    fileChooser.launch(params.createIntent())
                } else {
                    fileCallback = null
                    callback?.onReceiveValue(null)
                }
                return true
            }

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: android.webkit.JsResult?
            ): Boolean {
                binding.tvWebStatus.text = "网页弹窗：${message.orEmpty()}"
                return super.onJsAlert(view, url, message, result)
            }
        }
        binding.webView.loadDataWithBaseURL("https://aifei.test/", HTML, "text/html", "UTF-8", null)
        binding.btnWebHome.setOnClickListener { finish() }
    }

    private companion object {
        const val HTML = """
            <!doctype html>
            <html lang="zh">
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1">
              <style>
                body { font-family: sans-serif; padding: 16px; background: #f5f7fb; color: #111827; }
                input, button { font-size: 16px; padding: 10px; margin: 6px 0; width: 100%; box-sizing: border-box; }
                .card { background: white; border-radius: 12px; padding: 16px; margin-bottom: 12px; }
                #result { color: #1b6ef3; font-weight: bold; }
              </style>
            </head>
            <body>
              <div class="card">
                <h2>网页测试</h2>
                <p>这是 WebView 内的 HTML 页面。</p>
                <input id="name" placeholder="输入文字（WebView 输入框）">
                <button onclick="submitName()">提交网页表单</button>
                <button onclick="alert('这是网页 JS 弹窗')">打开网页弹窗</button>
                <p id="result">等待提交</p>
              </div>
              <div class="card">
                <h3>文件输入</h3>
                <input id="file" type="file">
                <p id="fileName">未选择文件</p>
              </div>
              <div class="card" id="section2">
                <h3>页面锚点</h3>
                <p>这里是网页的第二段内容。</p>
                <a href="#top">回到顶部</a>
              </div>
              <script>
                function submitName() {
                  const value = document.getElementById('name').value || '（空）';
                  document.getElementById('result').textContent = '网页提交成功：' + value;
                }
                document.getElementById('file').addEventListener('change', function () {
                  const name = this.files && this.files[0] ? this.files[0].name : '未选择文件';
                  document.getElementById('fileName').textContent = '已选择：' + name;
                });
              </script>
            </body>
            </html>
        """
    }
}
