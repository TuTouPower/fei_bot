package com.aifei.testapp

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.aifei.testapp.databinding.ActivityTestMediaBinding
import com.aifei.testapp.databinding.ViewTestGalleryPageBinding

class TestMediaActivity : TestBaseActivity() {
    private lateinit var binding: ActivityTestMediaBinding
    private var audio: MediaPlayer? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            binding.imageView.setImageURI(uri)
            show("已选择图片：$uri")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestMediaBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.videoView.setOnPreparedListener { show("视频已就绪") }
        binding.videoView.setOnCompletionListener { show("视频播放完成") }
        binding.videoView.setOnErrorListener { _, _, _ ->
            show("视频播放失败")
            true
        }
        binding.videoView.setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.test_video}"))
        binding.btnVideoPlay.setOnClickListener {
            binding.videoView.start()
            show("视频播放中")
        }
        binding.btnVideoPause.setOnClickListener {
            if (binding.videoView.isPlaying) binding.videoView.pause()
            show("视频已暂停")
        }
        binding.btnVideoRestart.setOnClickListener {
            binding.videoView.seekTo(0)
            binding.videoView.start()
            show("视频重新播放")
        }

        binding.btnPickImage.setOnClickListener {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        binding.btnAudioPlay.setOnClickListener {
            if (audio == null) {
                audio = MediaPlayer.create(this, R.raw.test_audio)?.apply {
                    setOnCompletionListener { player ->
                        if (audio === player) show("音频播放完成")
                    }
                    setOnErrorListener { player, _, _ ->
                        if (audio === player) {
                            audio = null
                            player.release()
                            show("音频播放失败")
                        }
                        true
                    }
                }
            }
            val player = audio
            if (player == null) {
                show("音频播放失败")
                return@setOnClickListener
            }
            player.start()
            show("音频播放中")
        }
        binding.btnAudioPause.setOnClickListener {
            if (audio?.isPlaying == true) audio?.pause()
            show("音频已暂停")
        }
        binding.btnAudioStop.setOnClickListener {
            audio?.stop()
            audio?.release()
            audio = null
            show("音频已停止")
        }

        val gallery = binding.mediaPager
        gallery.adapter = GalleryAdapter()
        showGalleryPage()
        gallery.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_IDLE) showGalleryPage()
            }
        })
        binding.btnMediaHome.setOnClickListener { finish() }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        showGalleryPage()
    }

    private fun showGalleryPage() {
        val gallery = binding.mediaPager
        gallery.contentDescription = "画廊第 ${gallery.currentItem + 1} 页"
    }

    private fun show(text: String) {
        binding.tvMediaStatus.text = text
    }

    override fun onPause() {
        if (binding.videoView.isPlaying) binding.videoView.pause()
        if (audio?.isPlaying == true) audio?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        audio?.release()
        audio = null
        super.onDestroy()
    }

    private inner class GalleryAdapter : RecyclerView.Adapter<GalleryAdapter.Holder>() {
        private val pageColors = listOf("#1B6EF3", "#15803D", "#B45309")
        private val labels = listOf("图片 1", "图片 2", "图片 3")

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val item = ViewTestGalleryPageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(item)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.binding.root.background = GradientDrawable().apply {
                setColor(Color.parseColor(pageColors[position]))
            }
            holder.binding.tvGalleryPage.text = labels[position]
        }

        override fun getItemCount() = labels.size

        inner class Holder(val binding: ViewTestGalleryPageBinding) : RecyclerView.ViewHolder(binding.root)
    }
}
