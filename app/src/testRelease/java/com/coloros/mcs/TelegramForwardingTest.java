package com.coloros.mcs;

import static org.junit.Assert.*;
import android.content.Context;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=33)
public class TelegramForwardingTest {
    private static final String TOKEN="123456789:synthetic_test_bot_token_01234567890";
    private static final String CHAT="-1001234567890";
    private Context context;
    private final ArrayDeque<Runnable> queue=new ArrayDeque<>();
    private final ArrayList<String> sent=new ArrayList<>();
    private final NotificationForwarding.TokenVault vault=new NotificationForwarding.TokenVault(){
        public String seal(String token){ assertEquals(TOKEN,token);return "telegram-test-ciphertext"; }
        public String open(String sealed){ assertEquals("telegram-test-ciphertext",sealed); return TOKEN; }
    };
    @Before public void setup(){
        context=RuntimeEnvironment.getApplication();
        context.getSharedPreferences("notification_forwarding",0).edit().clear().commit();
    }
    private NotificationForwarding.TelegramEngine engine(){
        return new NotificationForwarding.TelegramEngine(queue::add,(token,chat,title,body)->{
            assertEquals(TOKEN,token);sent.add(chat+"|"+title+"|"+body);return true;
        },vault);
    }
    private void configure(){
        NotificationForwarding.selectChannel(context,NotificationForwarding.TELEGRAM_ID);
        NotificationForwarding.saveTelegram(context,CHAT,TOKEN,false,vault);
    }
    @Test public void telegramIsAnIndependentSingleSelectedOptInChannel(){
        assertEquals(List.of("ntfy","telegram"),NotificationForwarding.channels(context).stream().map(NotificationForwarding.Channel::id).toList());
        assertEquals("ntfy",NotificationForwarding.selectedChannel(context));
        var engine=engine();
        configure();
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertTrue(NotificationForwarding.telegramSettings(context).configured());
        assertTrue(NotificationForwarding.telegramSettings(context).hasToken());
        assertFalse(context.getSharedPreferences("notification_forwarding",0).getAll().toString().contains(TOKEN));
        engine.enqueue(context,"synthetic.app","标题","内容");
        assertTrue(queue.isEmpty());
        NotificationForwarding.setMasterEnabled(context,true);
        engine.enqueue(context,"synthetic.app","标题","内容");
        engine.enqueue(context,"org.telegram.messenger","loop","loop");
        engine.enqueue(context,"org.telegram.messenger.web","loop","loop");
        engine.enqueue(context,"org.thunderdog.challegram","loop","loop");
        engine.enqueue(context,context.getPackageName(),"self","self");
        assertEquals(1,queue.size());queue.remove().run();
        assertEquals(List.of(CHAT+"|[synthetic.app] 标题|内容"),sent);
        assertEquals("已转发",NotificationForwarding.telegramSettings(context).status());
        assertTrue(NotificationForwarding.telegramSettings(context).enabled());
        assertFalse(NotificationForwarding.settings(context).enabled());
    }
    @Test public void changingChatOrProviderInvalidatesQueuedNotificationsAndRetainsIndependentSettings(){
        configure(); NotificationForwarding.setMasterEnabled(context,true);
        var engine=engine();
        engine.enqueue(context,"synthetic.app","queued","body");
        NotificationForwarding.saveTelegram(context,"@example_channel","",false,vault);
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertTrue(NotificationForwarding.telegramSettings(context).hasToken());
        NotificationForwarding.setMasterEnabled(context,true);
        queue.remove().run();assertTrue(sent.isEmpty());
        engine.enqueue(context,"synthetic.app","queued","body");
        NotificationForwarding.selectChannel(context,NotificationForwarding.NTFY_ID);
        NotificationForwarding.save(context,"https://ntfy.invalid","example","",false);
        NotificationForwarding.setMasterEnabled(context,true);
        queue.remove().run();assertTrue(sent.isEmpty());
        assertEquals("example",NotificationForwarding.settings(context).topic());
        assertEquals("@example_channel",NotificationForwarding.telegramSettings(context).chatId());
        NotificationForwarding.selectChannel(context,NotificationForwarding.TELEGRAM_ID);
        assertFalse(NotificationForwarding.masterEnabled(context));
        NotificationForwarding.setMasterEnabled(context,true);
        engine.enqueue(context,"synthetic.app","next","body");queue.remove().run();
        assertEquals(List.of("@example_channel|[synthetic.app] next|body"),sent);
        NotificationForwarding.saveTelegram(context,"@example_channel","",true,vault);
        assertFalse(NotificationForwarding.telegramSettings(context).configured());
        assertFalse(NotificationForwarding.masterEnabled(context));
        assertThrows(IllegalArgumentException.class,()->NotificationForwarding.setMasterEnabled(context,true));
    }
    @Test public void invalidTelegramInputAndFailedVaultDoNotReplaceSavedDestination(){
        configure();
        var before=NotificationForwarding.telegramSettings(context);
        for(String chat:new String[]{"0","https://evil.invalid","1/2","@x","4503599627370496","-4503599627370496","1.2"})
            assertThrows(IllegalArgumentException.class,()->NotificationForwarding.saveTelegram(context,chat,TOKEN,false,vault));
        for(String token:new String[]{"123:bad","123:token/evil.invalid/","123:abcdefghij?token=secret","123:abc\r\nabc","https://example.invalid/","123:abcdefghijklmnopqrstuvwxyz/anything"})
            assertThrows(IllegalArgumentException.class,()->NotificationForwarding.saveTelegram(context,CHAT,token,false,vault));
        assertThrows(IllegalStateException.class,()->NotificationForwarding.saveTelegram(context,"@example_channel",TOKEN,false,new NotificationForwarding.TokenVault(){
            public String seal(String token)throws Exception{throw new IOException("sensitive-test-error");}
            public String open(String sealed){return "";}
        }));
        assertEquals(before,NotificationForwarding.telegramSettings(context));
        // Saving inactive Telegram must not revive the old one-switch ntfy config.
        var prefs=context.getSharedPreferences("notification_forwarding",0);
        prefs.edit().clear().putBoolean("enabled",true).putBoolean("ntfy_enabled",false)
                .putString("server","https://ntfy.invalid/").putString("topic","sample").commit();
        NotificationForwarding.saveTelegram(context,CHAT,TOKEN,false,vault);
        assertFalse(NotificationForwarding.masterEnabled(context));
    }
    @Test public void requestIsFixedHttpsPostLiteralTextAndChecksTelegramOkWithoutRedirects()throws Exception{
        var connections=new ArrayList<Response>();
        NotificationForwarding.ConnectionFactory factory=url->{
            var c=new Response(url,200,connections.isEmpty()?"{\"ok\":true}":"{\"ok\":false}");
            connections.add(c);return c;
        };
        assertTrue(NotificationForwarding.publishTelegram(TOKEN,CHAT,"<literal>","文本",factory));
        assertFalse(NotificationForwarding.publishTelegram(TOKEN,"@example_channel","title","body",factory));
        for(var c:connections){
            assertEquals("https://api.telegram.org/bot"+TOKEN+"/sendMessage",c.getURL().toString());
            assertEquals("POST",c.getRequestMethod());assertFalse(c.getInstanceFollowRedirects());
            assertTrue(c.getDoOutput());assertFalse(c.getUseCaches());assertTrue(c.disconnected);
            assertEquals(5000,c.getConnectTimeout());assertEquals(5000,c.getReadTimeout());
            assertEquals("application/json; charset=UTF-8",c.getRequestProperty("Content-Type"));
            var json=new JSONObject(c.bytes.toString(StandardCharsets.UTF_8.name()));
            assertFalse(json.has("parse_mode"));assertTrue(json.getJSONObject("link_preview_options").getBoolean("is_disabled"));
        }
        var first=new JSONObject(connections.get(0).bytes.toString(StandardCharsets.UTF_8.name()));
        assertEquals(Long.parseLong(CHAT),first.getLong("chat_id"));
        assertEquals("<literal>\n文本",first.getString("text"));
        var second=new JSONObject(connections.get(1).bytes.toString(StandardCharsets.UTF_8.name()));
        assertEquals("@example_channel",second.getString("chat_id"));
        var seen=new ArrayList<Response>();
        assertFalse(NotificationForwarding.publishTelegram(TOKEN,CHAT,"t","b",url->{var c=new Response(url,302,"{\"ok\":true}");seen.add(c);return c;}));
        assertEquals(1,seen.size());assertFalse(seen.get(0).read);
        assertFalse(NotificationForwarding.publishTelegram(TOKEN,CHAT,"t","b",url->new Response(url,200,"{\"ok\":\"true\"}")));
        assertFalse(NotificationForwarding.publishTelegram(TOKEN,CHAT,"t","b",url->new Response(url,200,"invalid")));
        assertFalse(NotificationForwarding.publishTelegram(TOKEN,CHAT,"t","b",url->new Response(url,200,"x".repeat(65537))));
        String limit=NotificationForwarding.limitTelegramText("A"+"😀".repeat(3000),4096);
        assertTrue(limit.length()<=4096);
        assertFalse(Character.isHighSurrogate(limit.charAt(limit.length()-1)));
    }
    private static final class Response extends javax.net.ssl.HttpsURLConnection{
        final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        final int response;final String json;boolean disconnected,read;
        Response(URL url,int response,String json){super(url);this.response=response;this.json=json;}
        @Override public OutputStream getOutputStream(){return bytes;}
        @Override public InputStream getInputStream(){read=true;return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));}
        @Override public InputStream getErrorStream(){throw new AssertionError("error body must not be read");}
        @Override public int getResponseCode(){return response;}
        @Override public void disconnect(){disconnected=true;}
        @Override public boolean usingProxy(){return false;}
        @Override public void connect(){throw new AssertionError("mock must not connect");}
        @Override public String getCipherSuite(){return "synthetic";}
        @Override public java.security.cert.Certificate[] getLocalCertificates(){return null;}
        @Override public java.security.cert.Certificate[] getServerCertificates(){return null;}
    }
}