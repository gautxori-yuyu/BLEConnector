package com.automagic.bleconnector;

import org.json.JSONObject;

import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.Random;

/**
 * Firma digest SHA-256 del RPC Shelly (extraida de BleReceiver, misma logica).
 * org.json escapa "/" como "\\/" y el Shelly no lo acepta: se deshace al final.
 */
public final class ShellyRpcAuth {

	private ShellyRpcAuth() {}

	public static String firmarPeticionShelly(String originalJson, String user, String pass, String realm, Object nonce, int nc)
		 throws Exception
		{
		long cnonce 		= Math.abs(new Random().nextLong()) % 100000000L;
		String ha1			= sha256Hex(user + ":" + realm + ":" + pass);
		String ha2			= sha256Hex("dummy_method:dummy_uri");
		String responseHash = sha256Hex(ha1 + ":" + nonce + ":" + nc + ":" + cnonce + ":auth:" + ha2);
		JSONObject req		= new JSONObject(originalJson);
		JSONObject auth 	= new JSONObject();
		auth.put("realm", realm);
		auth.put("username", user);
		auth.put("nonce", nonce);
		auth.put("cnonce", cnonce);
		auth.put("response", responseHash);
		auth.put("algorithm", "SHA-256");
		req.put("auth", auth);

		// org.json escapa "/" como "\/" y el Shelly no lo interpreta: se deshace
		return req.toString().replace("\\/", "/");
		}

	public static String sha256Hex(String input) throws Exception
		{
		MessageDigest md	= MessageDigest.getInstance("SHA-256");
		byte[] digest		= md.digest(input.getBytes(Charset.forName("UTF-8")));
		StringBuilder sb	= new StringBuilder();

		for (int i = 0; i < digest.length; i++)
			{
			sb.append(String.format("%02x", digest[i] &0xff));
			}

		return sb.toString();
		}

}
