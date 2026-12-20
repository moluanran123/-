package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `intentRouter maps Douyin and cross-app accessibility gestures`() {
    val router = com.example.engine.FastIntentRouter(
      ApplicationProvider.getApplicationContext()
    )
    val next = router.route("下一个", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.NEXT_VIDEO,
      next.gestureType
    )

    val like = router.route("帮我点赞呀", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.DOUBLE_TAP_LIKE,
      like.gestureType
    )

    val comments = router.route("打开评论", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.OPEN_COMMENTS,
      comments.gestureType
    )

    val back = router.route("返回", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.GLOBAL_BACK,
      back.gestureType
    )

    val clickNode = router.route("点击搜索", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.CLICK_TEXT_NODE,
      clickNode.gestureType
    )
    org.junit.Assert.assertEquals("搜索", clickNode.targetText)

    val closeCross = router.route("点击右上角的叉号", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP,
      closeCross.gestureType
    )

    val openCross = router.route("打开右上角的叉号", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP,
      openCross.gestureType
    )

    val clickComments = router.route("点击评论区", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.OPEN_COMMENTS,
      clickComments.gestureType
    )

    val whereComments = router.route("你是不懂评论区在哪里", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.GUI_GROUNDING_TAP,
      whereComments.gestureType
    )
  }

  @Test
  fun `visualCoordCache persists and invalidates per app package`() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    com.example.accessibility.VisualCoordCache.clearAll(ctx)

    com.example.accessibility.VisualCoordCache.recordVerified(
      context = ctx,
      packageName = "com.ss.android.ugc.aweme",
      rawTarget = "点击评论区",
      normX = 915,
      normY = 640,
      modelUsed = "glm-4v-flash"
    )
    val hit = com.example.accessibility.VisualCoordCache.lookup(ctx, "com.ss.android.ugc.aweme", "打开评论")
    org.junit.Assert.assertNotNull(hit)
    org.junit.Assert.assertEquals(915, hit!!.normX)
    org.junit.Assert.assertEquals(640, hit.normY)

    val otherApp = com.example.accessibility.VisualCoordCache.lookup(ctx, "com.tencent.mm", "打开评论")
    org.junit.Assert.assertNull(otherApp)

    com.example.accessibility.VisualCoordCache.invalidate(ctx, "com.ss.android.ugc.aweme", "评论")
    org.junit.Assert.assertNull(
      com.example.accessibility.VisualCoordCache.lookup(ctx, "com.ss.android.ugc.aweme", "评论")
    )
  }

  @Test
  fun `intentRouter maps WeChat mini-program home shortcuts cleanly`() {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    val router = com.example.engine.FastIntentRouter(ctx)

    val luckin = router.route("打开瑞幸小程序", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.OPEN_HOME_SHORTCUT,
      luckin.gestureType
    )
    org.junit.Assert.assertEquals("瑞幸", luckin.targetText)

    val homeCode = router.route("去首页打开微信里面的健康码小程序", emptyList()) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.OPEN_HOME_SHORTCUT,
      homeCode.gestureType
    )
    org.junit.Assert.assertEquals("健康码", homeCode.targetText)

    val meituanMini = router.route(
      "打开美团外卖小程序",
      listOf(com.example.model.InstalledAppEntry(label = "美团", packageName = "com.sankuai.meituan"))
    ) as com.example.engine.RoutedAction.ShortVideoControl
    org.junit.Assert.assertEquals(
      com.example.engine.RoutedAction.AccessibilityGestureType.OPEN_HOME_SHORTCUT,
      meituanMini.gestureType
    )
    org.junit.Assert.assertEquals("美团外卖", meituanMini.targetText)
  }
}
