/*
Copyright (c) 2013 Max Lungarella

This file is part of Aips2SQLite.

Aips2SQLite is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program. If not, see <http://www.gnu.org/licenses/>.
*/

package com.maxl.java.aips2sqlite;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.logging.Level;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import jakarta.xml.soap.MessageFactory;
import jakarta.xml.soap.MimeHeaders;
import jakarta.xml.soap.SOAPBody;
import jakarta.xml.soap.SOAPConnection;
import jakarta.xml.soap.SOAPConnectionFactory;
import jakarta.xml.soap.SOAPElement;
import jakarta.xml.soap.SOAPEnvelope;
import jakarta.xml.soap.SOAPException;
import jakarta.xml.soap.SOAPMessage;
import jakarta.xml.soap.SOAPPart;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Source;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;
import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPFile;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.lang3.RegExUtils;
import org.apache.commons.lang3.StringUtils;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.Document;
import org.w3c.dom.ls.DOMImplementationLS;
import org.w3c.dom.ls.LSSerializer;

import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.html.HtmlPage;
import com.gargoylesoftware.htmlunit.html.HtmlSubmitInput;

public class AllDown {

	public void downAipsXml(String file_medical_infos_xsd, String file_medical_infos_xml) {
		// http://download.swissmedicinfo.ch/
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Suppress all warnings!
			java.util.logging.Logger.getLogger("com.gargoylesoftware").setLevel(Level.OFF);
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading AIPS file... ");
			else {
				pb.init("- Downloading AIPS file... ");
				pb.start();
			}

			WebClient webClient = new WebClient();
			// Get Swissmedic webpage
			HtmlPage currentPage = webClient.getPage("http://download.swissmedicinfo.ch/");
			// Simulate button click on "OK" button: no longer needed as of transition to Refdata Foundation
			//HtmlSubmitInput acceptBtn = currentPage.getElementByName("ctl00$MainContent$btnOK");
			//currentPage = acceptBtn.click();
			// Simulate button click on "Yes" button
			HtmlSubmitInput acceptBtn = currentPage.getElementByName("ctl00$MainContent$BtnYes");

			InputStream is = acceptBtn.click().getWebResponse().getContentAsStream();

			File destination = new File("./downloads/tmp/aips.zip");
			FileUtils.copyInputStreamToFile(is, destination);

			is.close();
			webClient.close();

			if (!disp)
				pb.stopp();

			unzipToTemp(destination);

			// Copy file ./tmp/unzipped_preparations/Preparations.xml to ./xml/bag_preparations_xml.xml
			File folder = new File("./downloads/tmp/unzipped_tmp");
			File[] listOfFiles = folder.listFiles();
			for (int i=0; i<listOfFiles.length; ++i) {
				if (listOfFiles[i].isFile()) {
					String file = listOfFiles[i].getName();
					if (file.endsWith(".xml")) {
						File src = new File("./downloads/tmp/unzipped_tmp/" + file);
						String xmlBody = Files.readString(src.toPath());
						if (xmlBody.startsWith("\uFEFF")) {
							xmlBody = xmlBody.substring(1);
						}
						// Note: parsing the Document tree and using the removeAttribute function is hopeless!
						xmlBody = RegExUtils.removeAll(xmlBody, "xmlns.*?\".*?\"");
						xmlBody = RegExUtils.removeAll(xmlBody, "xsi.*?\".*?\" ");
						long len = writeToFile(xmlBody, file_medical_infos_xml);

						// Stop timer
						long stopTime = System.currentTimeMillis();
						System.out.println("\r- Downloading AIPS file... " + len/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");
					} else if (file.endsWith(".xsd")) {
						File src = new File("./downloads/tmp/unzipped_tmp/" + file);
						File dst = new File(file_medical_infos_xsd);
						FileUtils.copyFile(src, dst);
					}
				}
			}

			// Delete folder ./tmp
			FileUtils.deleteDirectory(new File("./downloads/tmp"));
		} catch(Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downAipsXml'");
			e.printStackTrace();
			return;
		}
	}

	/** The page the Swissmedic lists hang off since the new Swissmedic website of 01.12.2026. */
	static final String SWISSMEDIC_LISTING_URL = "https://www.swissmedic.ch/de/therapeutic-products-lists-data/listen-und-verzeichnisse/verzeichnisse-humanarzneimittel.html";

	/**
	 * The download URL of a Swissmedic list, read off the listing page by its
	 * file name (e.g. "zugelassene-packungen-ham"). The new website links the
	 * lists as /dam/jcr:<uuid>/<name>_de_fr.<hash>.xlsx and the hash changes
	 * with every update, so the URL cannot be hard-coded any more.
	 */
	static String swissmedicListUrl(String fileName) throws IOException {
		String html = IOUtils.toString(new URL(SWISSMEDIC_LISTING_URL), "UTF-8");
		// Swissmedic renames the files between updates: on 01.12.2026 the list was
		// "zugelassene-packungen-ham_de_fr.<hash>.xlsx", a week later
		// "Zugelassene_Packungen%20HAM_30112026.<hash>.xlsx". Match the words of
		// fileName in order, with any of - _ space or %20 between them.
		StringBuilder words = new StringBuilder();
		for (String w : fileName.split("[-_\\s]+")) {
			if (words.length() > 0)
				words.append("(?:[-_\\s]|%20)+");
			words.append(java.util.regex.Pattern.quote(w));
		}
		java.util.regex.Matcher m = java.util.regex.Pattern
			.compile("href=\"([^\"]*/" + words + "[^\"/]*\\.xlsx?)\"", java.util.regex.Pattern.CASE_INSENSITIVE)
			.matcher(html);
		if (!m.find())
			throw new IOException("no link to " + fileName + " on " + SWISSMEDIC_LISTING_URL);
		String href = m.group(1).replace("&amp;", "&");
		return href.startsWith("http") ? href : "https://www.swissmedic.ch" + href;
	}

	/** The "Stand / Etat au: dd.mm.yyyy" date in a Swissmedic list's header, or null. */
	static java.time.LocalDate swissmedicStand(File xlsx) {
		if (!isZipFile(xlsx))
			return null;
		try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(xlsx)) {
			ZipEntry e = zip.getEntry("xl/sharedStrings.xml");
			if (e == null)
				return null;
			String strings = IOUtils.toString(zip.getInputStream(e), "UTF-8");
			java.util.regex.Matcher m = java.util.regex.Pattern
				.compile("Stand\\s*/\\s*[E\u00c9]tat au:?\\s*(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})")
				.matcher(strings);
			if (!m.find())
				return null;
			return java.time.LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
		} catch (Exception ex) {
			return null;
		}
	}

	public void downPackungenXls(String file_packages_xls) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Packungen file... ");
			else {
				pb.init("- Downloading Packungen file... ");
				pb.start();
			}

			// Swissmedic moved to a new website on 01.12.2026: every old
			// /dam/swissmedic/... URL answers 404 and the list is linked by file
			// name from SWISSMEDIC_LISTING_URL. The same day the new site served the
			// list dated 28.02.2026 after the old one had served 31.10.2026, so the
			// download goes to a scratch file and replaces the cached list only when
			// it is an xlsx whose "Stand" is not older than the cached one's -- the
			// cached file in downloads/ is the last good copy.
			URL url = new URL(swissmedicListUrl("zugelassene-packungen-ham"));
			File destination = new File(file_packages_xls);
			File scratch = new File(file_packages_xls + ".part");
			FileUtils.copyURLToFile(url, scratch, 60000, 60000);

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			java.time.LocalDate stand = swissmedicStand(scratch);
			java.time.LocalDate kept = swissmedicStand(destination);
			if (!isZipFile(scratch)) {
				scratch.delete();
				System.err.println("\r- Downloading Packungen file... NOT an xlsx (" + url + "); keeping the previous file dated " + kept);
			} else if (stand != null && kept != null && stand.isBefore(kept)) {
				scratch.delete();
				System.err.println("\r- Downloading Packungen file... " + url + " is dated " + stand + ", older than the cached list dated " + kept + "; keeping the cached one");
			} else {
				Files.move(scratch.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
				System.out.println("\r- Downloading Packungen file... " + destination.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec, Stand " + stand);
			}
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downPackungenXls' -- keeping the previous file " + file_packages_xls + " dated " + swissmedicStand(new File(file_packages_xls)));
			e.printStackTrace();
		}
	}

	public void downSwissindexXml(String language, String file_refdata_pharma_xml) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Swissindex (" + language + ") file... ");
			else {
				pb.init("- Downloading Swissindex (" + language + ") file... ");
				pb.start();
			}

			SOAPMessage soapRequest = MessageFactory.newInstance().createMessage();

			// Setting SOAPAction header line
			MimeHeaders headers = soapRequest.getMimeHeaders();
			headers.addHeader("SOAPAction", "http://swissindex.e-mediat.net/SwissindexPharma_out_V101/DownloadAll");

			SOAPPart soapPart = soapRequest.getSOAPPart();
			SOAPEnvelope envelope = soapPart.getEnvelope();
			SOAPBody soapBody = envelope.getBody();
			// Construct SOAP request message
			SOAPElement soapBodyElement1 = soapBody.addChildElement("pharmacode", "", "http://swissindex.e-mediat.net/SwissindexPharma_out_V101");
			soapBodyElement1.addTextNode("DownloadAll");
			SOAPElement soapBodyElement2 = soapBody.addChildElement("lang", "", "http://swissindex.e-mediat.net/SwissindexPharma_out_V101");
			if (language.equals("DE"))
				soapBodyElement2.addTextNode("DE");
			else if (language.equals("FR"))
				soapBodyElement2.addTextNode("FR");
			else {
				System.err.println("down_swissindex_xml: wrong language!");
				return;
			}
			soapRequest.saveChanges();

			SOAPConnectionFactory soapConnectionFactory = SOAPConnectionFactory.newInstance();
			SOAPConnection connection = soapConnectionFactory.createConnection();
			String wsURL = "https://swissindex.refdata.ch/Swissindex/Pharma/ws_Pharma_V101.asmx?WSDL";
			SOAPMessage soapResponse = connection.call(soapRequest, wsURL);

			Document doc = soapResponse.getSOAPBody().extractContentAsDocument();
			String strBody = getStringFromDoc(doc);
			String xmlBody = prettyFormat(strBody);
			// Note: parsing the Document tree and using the removeAttribute function is hopeless!
			xmlBody = RegExUtils.removeAll(xmlBody, "xmlns.*?\".*?\" ");
			long len = writeToFile(xmlBody, file_refdata_pharma_xml);

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			System.out.println("\r- Downloading Swissindex (" + language + ") file... " + len/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");

			connection.close();

		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downSwissindexXml'");
			e.printStackTrace();
		}
	}

	public void downRefdataPharmaXml(String file_refdata_pharma_xml) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Refdatabase pharma file... ");
			else {
				pb.init("- Downloading Refdatabase pharma file... ");
				pb.start();
			}

			File destination = new File("./downloads/tmp/refdata.zip");
			URL url = new URL("https://files.refdata.ch/simis-public-prod/Articles/1.0/Refdata.Articles.zip");
			FileUtils.copyURLToFile(url, destination, 60000, 60000);

			unzipToTemp(destination);

			File folder = new File("./downloads/tmp/unzipped_tmp");
			File[] listOfFiles = folder.listFiles();
			File dst = null;
			for (int i=0; i<listOfFiles.length; ++i) {
				if (listOfFiles[i].isFile()) {
					String file = listOfFiles[i].getName();
					if (file.endsWith("Refdata.Articles.xml")) {
						File src = new File("./downloads/tmp/unzipped_tmp/" + file);
						dst = new File(file_refdata_pharma_xml);
						FileUtils.copyFile(src, dst);
						break;
					}
				}
			}
			if (dst == null) {
				System.err.println(" Error in downRefdataPharmaXml: Cannot find Refdata.Articles.xml");
			}

			// Delete folder ./tmp
			FileUtils.deleteDirectory(new File("./downloads/tmp"));

			String xmlBody = Files.readString(Paths.get(file_refdata_pharma_xml));

			if (xmlBody.startsWith("\uFEFF")) {
				xmlBody = xmlBody.substring(1);
			}
			// Note: parsing the Document tree and using the removeAttribute function is hopeless!
			xmlBody = RegExUtils.removeAll(xmlBody, "xmlns.*?\".*?\"");
			xmlBody = RegExUtils.removeAll(xmlBody, "xsi.*?\".*?\" ");
			long len = writeToFile(xmlBody, file_refdata_pharma_xml);

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			System.out.println("\r- Downloading Refdata pharma file... " + dst.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downRefdataPharmaXml'");
			e.printStackTrace();
		}
	}

	public void downRefdataAllHtml(String dir_refdata_all_html) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Refdata allhtml file... ");
			else {
				pb.init("- Downloading Refdata allhtml file... ");
				pb.start();
			}

			File refdataDir = new File(dir_refdata_all_html);
			if (refdataDir.exists() && refdataDir.isDirectory()) {
				FileUtils.deleteDirectory(refdataDir);
			}
			// If the directory that this entry should be inflated under does not exist, create it
			if (!refdataDir.exists() && !refdataDir.mkdir()) {
				throw new ZipException("Could not create directory " + dir_refdata_all_html + "\n");
			}

			File destination = new File("./downloads/tmp/refdata-allhtml.zip");
			URL url = new URL("https://files.refdata.ch/simis-public-prod/MedicinalDocuments/AllHtml.zip");
			FileUtils.copyURLToFile(url, destination, 60000, 60000);

			unzipToTemp(destination);

			File folder = new File("./downloads/tmp/unzipped_tmp");
			File[] listOfFiles = folder.listFiles();
			for (int i=0; i<listOfFiles.length; ++i) {
				if (listOfFiles[i].isFile()) {
					String file = listOfFiles[i].getName();
					File src = new File("./downloads/tmp/unzipped_tmp/" + file);
					File dst = new File(dir_refdata_all_html + "/" + file);
					FileUtils.copyFile(src, dst);
				}
			}

			// Delete folder ./tmp
			FileUtils.deleteDirectory(new File("./downloads/tmp"));

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			System.out.println("\r- Downloading Refdata allhtml file... in " + (stopTime-startTime)/1000.0f + " sec");
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downRefdataAllHtml'");
			e.printStackTrace();
		}
	}

	public void downRefdataPartnerXml(String file_refdata_partner_xml) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Refdata partner file... ");
			else {
				pb.init("- Downloading Refdata partner file... ");
				pb.start();
			}

			// Create SOAP request
			SOAPMessage soapRequest = MessageFactory.newInstance().createMessage();
			// Set SOAPAction and X-API-Key headers
			MimeHeaders headers = soapRequest.getMimeHeaders();
			headers.addHeader("SOAPAction", "http://refdatabase.refdata.ch/Download");
			String apiKey = System.getenv("REFDATA_API_KEY");
			if (apiKey == null || apiKey.isEmpty()) {
				throw new RuntimeException("REFDATA_API_KEY environment variable not set. Register at developer.refdata.ch to obtain a key.");
			}
			headers.addHeader("X-API-Key", apiKey);
			// Set SOAP main request part
			SOAPPart soapPart = soapRequest.getSOAPPart();
			SOAPEnvelope envelope = soapPart.getEnvelope();
			SOAPBody soapBody = envelope.getBody();
			// Construct SOAP request message
			SOAPElement soapBodyElement1 = soapBody.addChildElement("DownloadPartnerInput", "", "http://refdatabase.refdata.ch/");
			SOAPElement soapBodyElementType = soapBodyElement1.addChildElement("TYPE", "", "http://refdatabase.refdata.ch/Partner_in");
			soapBodyElementType.addTextNode("ALL");
			SOAPElement soapBodyElementPType = soapBodyElement1.addChildElement("PTYPE", "", "http://refdatabase.refdata.ch/Partner_in");
			soapBodyElementPType.addTextNode("ALL");
			SOAPElement soapBodyElementTerm = soapBodyElement1.addChildElement("TERM", "", "http://refdatabase.refdata.ch/Partner_in");
			soapBodyElementTerm.addTextNode("");
			soapRequest.saveChanges();
			// Create connection to SOAP server
			SOAPConnectionFactory soapConnectionFactory = SOAPConnectionFactory.newInstance();
			SOAPConnection connection = soapConnectionFactory.createConnection();

			String wsURL = "https://api.refdata.ch/partner/1.0/Partner.asmx";
			SOAPMessage soapResponse = connection.call(soapRequest, wsURL);
			// Extract response
			Document doc = soapResponse.getSOAPBody().extractContentAsDocument();

			this.cleanNameSpace(doc);

			String strBody = getStringFromDoc(doc);

			String xmlBody = prettyFormat(strBody);
			xmlBody = StringUtils.remove(xmlBody, " xmlns=\"\"");

			long len = writeToFile(xmlBody, file_refdata_partner_xml);

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			System.out.println("\r- Downloading Refdata partner file... " + len/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");

			connection.close();

		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downRefdataPartnerXml'");
			e.printStackTrace();
		}
	}

	public Document cleanNameSpace(Document doc) {

		NodeList list = doc.getChildNodes();
		for (int i = 0; i < list.getLength(); i++) {
			removeNameSpace(list.item(i), "");
		}

		return doc;
	}
	private void removeNameSpace(Node node, String nameSpaceURI) {

		if (node.getNodeType() == Node.ELEMENT_NODE) {
			Document ownerDoc = node.getOwnerDocument();
			ownerDoc.renameNode(node, nameSpaceURI, node.getLocalName());
		}
		NodeList list = node.getChildNodes();
		for (int i = 0; i < list.getLength(); i++) {
			removeNameSpace(list.item(i), nameSpaceURI);
		}
	}

	public void downPreparationsXml(String file_preparations_xml) {
		// http://bag.e-mediat.net/SL2007.Web.External/File.axd?file=XMLPublications.zip
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Preparations file... ");
			else {
				pb.init("- Downloading Preparations file... ");
				pb.start();
			}

			URL url = new URL("https://www.spezialitaetenliste.ch/File.axd?file=XMLPublications.zip");
			File destination = new File("./downloads/tmp/preparations.zip");
			FileUtils.copyURLToFile(url, destination, 60000, 60000);

			unzipToTemp(destination);

			// Copy file ./tmp/unzipped_preparations/Preparations.xml to ./xml/bag_preparations_xml.xml
			File src = new File("./downloads/tmp/unzipped_tmp/Preparations.xml");
			File dst = new File(file_preparations_xml);
			FileUtils.copyFile(src, dst);

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			System.out.println("\r- Downloading Preparations file... " + dst.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");

			// Delete folder ./tmp
			FileUtils.deleteDirectory(new File("./downloads/tmp"));
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downPreparationsXml'");
			e.printStackTrace();
		}
	}

	private static final String FHIR_HOST = "https://epl.bag.admin.ch";
	private static final String FHIR_STATIC_BASE = FHIR_HOST + "/static/";
	private static final String FHIR_RESOURCE_INDEX = FHIR_HOST + "/api/sl/public/resources/current";

	/**
	 * Path of the current SL FHIR export according to BAG's resource index,
	 * or null when the index does not name one we can use.
	 *
	 * The index is the intended way to discover the export, but it has been
	 * answering "fhir": {"fileUrl": null} (seen 2026-08-01) and, since the
	 * 24.08.2026 move, an empty "fhir": {} (seen 2026-08-26). Jackson's asText()
	 * turns a JSON null into the *string* "null", which is how this code used to
	 * end up requesting /static/null and getting a 404.
	 */
	private String fhirNdjsonPathFromIndex() {
		try {
			URL apiUrl = new URL(FHIR_RESOURCE_INDEX);
			StringBuilder apiResponse = new StringBuilder();
			BufferedReader apiReader = new BufferedReader(new InputStreamReader(apiUrl.openStream(), "UTF-8"));
			String line;
			while ((line = apiReader.readLine()) != null) {
				apiResponse.append(line);
			}
			apiReader.close();

			com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
			com.fasterxml.jackson.databind.JsonNode root = mapper.readTree(apiResponse.toString());
			com.fasterxml.jackson.databind.JsonNode fhir = root.get("fhir");
			if (fhir == null)
				return null;
			// Since the move the index groups its entries ("excel" now carries
			// all/currentChanges/publication), so look one level down as well -
			// at the published list, never at the preliminary one beside it.
			String path = fhirFileUrl(fhir);
			if (path == null)
				path = fhirFileUrl(fhir.get("publication"));
			if (path == null)
				return null;
			// The index does not say which language it names, and an export
			// carries names and limitation texts in one language only. Take it
			// only when it is the language this run needs; the per-language
			// path below is right in every other case.
			if (!path.contains("-" + fhirLanguage() + ".ndjson")) {
				System.err.println(" Note: BAG resource index names " + path + ", not the "
						+ fhirLanguage() + " export");
				return null;
			}
			return path;
		} catch (Exception e) {
			System.err.println(" Note: BAG resource index unreadable (" + e + ")");
			return null;
		}
	}

	/** The "fileUrl" of an index node, or null when it carries none. */
	private String fhirFileUrl(com.fasterxml.jackson.databind.JsonNode node) {
		com.fasterxml.jackson.databind.JsonNode fileUrl = (node != null) ? node.get("fileUrl") : null;
		if (fileUrl == null || fileUrl.isNull() || fileUrl.asText().trim().isEmpty())
			return null;
		return fileUrl.asText().trim();
	}

	/**
	 * Language of the export to fetch. BAG publishes de, fr and it only, so an
	 * English run reads the German one: prices, SL flags, GTINs and Swissmedic
	 * numbers do not depend on the language, and the alternative is no BAG data
	 * at all.
	 */
	private String fhirLanguage() {
		String lang = CmlOptions.DB_LANGUAGE;
		if (lang.equals("fr") || lang.equals("it"))
			return lang;
		return "de";
	}

	/**
	 * Stable per-language location of the export, used when the index names
	 * none. Language matters: the export carries the medicine names and
	 * limitation texts in one language only, so a French run must not be fed
	 * the German file.
	 *
	 * BAG moved the export here on 24.08.2026 and announced it the next evening.
	 * The old /static/fhir/foph-sl-export-latest-<lang> alias now answers 404
	 * while the dated snapshots beside it stay in place, so the move shows up as
	 * a run that downloads nothing rather than as a crash. There is also a
	 * preliminary publication under /static/sl/preliminary/fhir/, which is not
	 * the list in force and which we do not use.
	 */
	private String fhirNdjsonFallbackPath() {
		return "sl/publication/fhir/foph-sl-publication-latest-" + fhirLanguage() + ".ndjson";
	}

	/** Index entries may name a full URL, an absolute path or a path below /static/. */
	private URL fhirNdjsonUrl(String path) throws IOException {
		if (path.startsWith("http://") || path.startsWith("https://"))
			return new URL(path);
		if (path.startsWith("/"))
			return new URL(FHIR_HOST + path);
		return new URL(FHIR_STATIC_BASE + path);
	}

	/** An export is a sequence of JSON bundles, one per line; an error page is not. */
	private boolean isFhirNdjson(File file) {
		if (!file.isFile() || file.length() == 0)
			return false;
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
			String first = reader.readLine();
			return first != null && first.trim().startsWith("{");
		} catch (Exception e) {
			return false;
		} finally {
			try { if (reader != null) reader.close(); } catch (IOException e) { /* ignore */ }
		}
	}

	public void downFhirNdjson(String file_fhir_ndjson) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();
		File destination = new File(file_fhir_ndjson);
		// Downloaded beside the target: a 404 page or a truncated body must not
		// replace the copy from the last good run, and an aborted download must
		// not leave the parser with half a file.
		File partial = new File(file_fhir_ndjson + ".part");

		try {
			// Ignore validation for https sites
			setNoValidation();

			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading BAG FHIR NDJSON file... ");
			else {
				pb.init("- Downloading BAG FHIR NDJSON file... ");
				pb.start();
			}

			// Step 1: Ask the resource index, fall back to the stable path
			String path = fhirNdjsonPathFromIndex();
			boolean fromIndex = (path != null);
			if (!fromIndex)
				path = fhirNdjsonFallbackPath();

			// Step 2: Download the NDJSON file
			URL ndjsonUrl = fhirNdjsonUrl(path);
			FileUtils.copyURLToFile(ndjsonUrl, partial, 60000, 60000);
			if (!isFhirNdjson(partial))
				throw new IOException("no NDJSON export at " + ndjsonUrl);
			Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);

			if (!disp)
				pb.stopp();
			long stopTime = System.currentTimeMillis();
			System.out.println("\r- Downloading BAG FHIR NDJSON file... " + destination.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec"
					+ (fromIndex ? "" : " (resource index names no FHIR export, used " + path + ")"));
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			FileUtils.deleteQuietly(partial);
			System.err.println(" Exception: in 'downFhirNdjson'");
			e.printStackTrace();
			// Say which data the run is about to use. Without this the parser
			// happily reads a file from an earlier run and reports a healthy
			// preparation count, so frozen prices look like a successful build.
			if (isFhirNdjson(destination)) {
				long days = (System.currentTimeMillis() - destination.lastModified()) / (24L * 60 * 60 * 1000);
				System.err.println(">> Keeping the previous " + destination.getName() + " (" + days
						+ " day(s) old): SL flags and prices come from that download, not from today.");
			} else {
				System.err.println(">> No BAG FHIR export available: SL flags and prices will be missing.");
			}
		}
	}

	public void downSwissDRGXlsx(String language, String file_swiss_drg_xlsx) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Ignore validation for https sites
			setNoValidation();

			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading Swiss DRG (" + language + ") file... ");
			else {
				pb.init("- Downloading Swiss DRG (" + language + ") file... ");
				pb.start();
			}

			URL url = null;
			if (language.equals("DE"))
				// swissdrg.org retired file id 1195/268 in September 2026 -- it now answers an HTML
				// page ("Ungueltige Datei") with status 200. 1444/1029 is the same catalogue
				// (Fallpauschalenkatalog SwissDRG 6.0 AV 2017/2017, genehmigt) under its current id.
				url = new URL("https://www.swissdrg.org/download_file/view/1444/1029");
			else if (language.equals("FR"))
				url = new URL("https://www.swissdrg.org/download_file/view/1361/447");
			else if (language.equals("IT"))
				url = new URL("https://www.swissdrg.org/download_file/view/1199/1031");
			if (url!=null) {
				// Last-good semantics: download to a scratch file and only replace the
				// published one when the body really is an OOXML (zip) package. swissdrg.org
				// serves an HTML error page with HTTP 200 for retired file ids, and until
				// September 2026 that page was written over the xlsx and made XSSFWorkbook
				// throw "Package should contain a content type part" -- aborting the run.
				File destination = new File(file_swiss_drg_xlsx);
				File scratch = new File(file_swiss_drg_xlsx + ".part");
				FileUtils.copyURLToFile(url, scratch, 60000, 60000);
				if (!disp)
					pb.stopp();
				long stopTime = System.currentTimeMillis();
				if (isZipFile(scratch)) {
					Files.move(scratch.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
					System.out.println("\r- Downloading Swiss DRG (" + language + ") file... " + destination.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");
				} else {
					scratch.delete();
					System.err.println("\r- Downloading Swiss DRG (" + language + ") file... NOT an xlsx (" + url + " answered something else, probably an HTML page); "
						+ (destination.exists() ? "keeping the previous file" : "no previous file, Swiss DRG info will be skipped"));
				}
			}
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downSwissDRGXls'");
			e.printStackTrace();
		}
	}

	/** True when the file starts with the zip local-file-header magic "PK\003\004" (every xlsx/docx does). */
	static boolean isZipFile(File f) {
		if (f == null || !f.isFile() || f.length() < 4)
			return false;
		try (FileInputStream in = new FileInputStream(f)) {
			byte[] magic = new byte[4];
			return in.read(magic) == 4 && magic[0] == 'P' && magic[1] == 'K' && magic[2] == 3 && magic[3] == 4;
		} catch (IOException e) {
			return false;
		}
	}

	public void downEPhaInteractionsCsv(String language, String file_interactions_csv) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Ignore validation for https sites
			setNoValidation();

			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading EPha interactions (" + language + ") file... ");
			else {
				pb.init("- Downloading EPha interactions file (" + language + ")... ");
				pb.start();
			}

			URL url = null;
			if (language.equals("DE"))
				url = new URL("https://raw.githubusercontent.com/zdavatz/oddb2xml_files/master/interactions_de_utf8.csv");
			else if (language.equals("FR"))
				url = new URL("https://raw.githubusercontent.com/zdavatz/oddb2xml_files/master/interactions_de_utf8.csv");

			if (url!=null) {
				File destination = new File(file_interactions_csv);
				FileUtils.copyURLToFile(url, destination, 60000, 60000);
				if (!disp)
					pb.stopp();
				long stopTime = System.currentTimeMillis();
				System.out.println("\r- Downloading EPha interactions (" + language + ") file... " + destination.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");
			}
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downInteractionsCsv'");
			e.printStackTrace();
		}
	}

	public void downEPhaProductsJson(String language, String file_products_json) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Ignore validation for https sites
			setNoValidation();

			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading EPha products (" + language + ") file... ");
			else {
				pb.init("- Downloading EPha products (" + language + ") file... ");
				pb.start();
			}

			URL url = null;
			if (language.equals("DE"))
				url = new URL("https://raw.githubusercontent.com/zdavatz/oddb2xml_files/master/products_de.json");
			else if (language.equals("FR"))
				url = new URL("https://raw.githubusercontent.com/zdavatz/oddb2xml_files/master/products_de.json");
			else if (language.equals("IT"))
				url = new URL("https://raw.githubusercontent.com/zdavatz/oddb2xml_files/master/products_de.json");
			if (url!=null) {
				File destination = new File(file_products_json);

				Files.copy(url.openStream(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);


				// FileUtils.copyURLToFile(url, destination, 60000, 60000);
				if (!disp)
					pb.stopp();
				long stopTime = System.currentTimeMillis();
				System.out.println("\r- Downloading EPha products (" + language + ") file... " + destination.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");
			}
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downInteractionsCsv'");
			e.printStackTrace();
		}
	}

	public void downEphaATCCodesCsv(String file_atc_codes_csv) {
		boolean disp = false;
		ProgressBar pb = new ProgressBar();

		try {
			// Ignore validation for https sites
			setNoValidation();

			// Start timer
			long startTime = System.currentTimeMillis();
			if (disp)
				System.out.print("- Downloading EPha ATC codes file... ");
			else {
				pb.init("- Downloading EPha ATC codes file... ");
				pb.start();
			}

			URL url = null;
			url = new URL("https://raw.githubusercontent.com/zdavatz/oddb2xml_files/master/atc_codes.csv");

			if (url!=null) {
				File destination = new File(file_atc_codes_csv);
				FileUtils.copyURLToFile(url, destination, 60000, 60000);
				if (!disp)
					pb.stopp();
				long stopTime = System.currentTimeMillis();
				System.out.println("\r- Downloading EPha ATC codes file... " + destination.length()/1024 + " kB in " + (stopTime-startTime)/1000.0f + " sec");
			}
		} catch (Exception e) {
			if (!disp)
				pb.stopp();
			System.err.println(" Exception: in 'downEphaATCCodesCsv'");
			e.printStackTrace();
		}
	}

	public void downIBSA() {
		String fl = "";
		String fp = "";
		String fs = "";
		try {
			FileInputStream glnCodesCsv = new FileInputStream(Constants.DIR_IBSA + "/access.ami.csv");
			BufferedReader br = new BufferedReader(new InputStreamReader(glnCodesCsv, "UTF-8"));
			String line;
			while ((line=br.readLine()) !=null ) {
				// Semicolon is used as a separator
				String[] gln = line.split(";");
				if (gln.length>2) {
					if (gln[0].equals("IbsaAmiko")) {
						fl = gln[0];
						fp = gln[1];
						fs = gln[2];
					}
				}
			}
			br.close();
		} catch(Exception e) {
			e.printStackTrace();
		}

		FTPClient ftp_client = new FTPClient();
		try {
			ftp_client.connect(fs, 21);
			ftp_client.login(fl, fp);
			ftp_client.enterLocalPassiveMode();
			ftp_client.changeWorkingDirectory("data");
			ftp_client.setFileType(FTP.BINARY_FILE_TYPE);

			int reply = ftp_client.getReplyCode();
			if (!FTPReply.isPositiveCompletion(reply)) {
				ftp_client.disconnect();
				System.err.println("FTP server refused connection.");
				return;
			}

			System.out.println("- Connected to server " + fs + "...");
			 //get list of filenames
			FTPFile[] ftpFiles = ftp_client.listFiles();

			List<String> list_remote_files = Arrays.asList("Konditionen.csv", "Targeting_diff.csv", "Address.csv");
			List<String> list_local_files = Arrays.asList(Constants.FILE_CUST_IBSA, Constants.FILE_TARG_IBSA, Constants.FILE_MOOS_ADDR);

			if (ftpFiles!=null && ftpFiles.length>0) {
				int index = 0;
				for (String remote_file : list_remote_files) {
					OutputStream os = new FileOutputStream(Constants.DIR_IBSA + "/" + list_local_files.get(index));
					System.out.print("- Downloading " + remote_file + " from server " + fs + "... ");

					boolean done = ftp_client.retrieveFile(remote_file, os);
					if (done)
						System.out.println("file downloaded successfully.");
					else
						System.out.println("error.");
					os.close();
					index++;
				}
			}
		} catch (IOException ex) {
			System.out.println("Error: " + ex.getMessage());
			ex.printStackTrace();
		} finally {
			try {
				if (ftp_client.isConnected()) {
					ftp_client.logout();
					ftp_client.disconnect();
				}
			} catch (IOException ex) {
				ex.printStackTrace();
			}
		}
	}

	public void downZurRose(String download_option, boolean test_mode_on) {
		String fl = "";
		String fp = "";
		String fs = "";
		try {
			FileInputStream access = new FileInputStream(Constants.DIR_ZURROSE + "/access.ami.csv");
			BufferedReader br = new BufferedReader(new InputStreamReader(access, "UTF-8"));
			String line;
			while ((line=br.readLine()) !=null ) {
				// Semicolon is used as a separator
				String[] gln = line.split(";");
				if (gln.length>2) {
					if (gln[0].equals("P_ywesee")) {
						fl = gln[0];
						fp = gln[1];
						fs = gln[2];
					}
				}
			}
			br.close();
		} catch(Exception e) {
			e.printStackTrace();
		}

		FTPClient ftp_client = new FTPClient();
		try {
			ftp_client.connect(fs, 21);
			ftp_client.login(fl, fp);
			ftp_client.enterLocalPassiveMode();
			ftp_client.setFileType(FTP.BINARY_FILE_TYPE);

			System.out.println("- Connected to server " + fs + "...");

			String[] working_dir = {"ywesee out", "ywesee in"};
			if (test_mode_on) {
				working_dir[0] = "ywesee outTest";
				working_dir[1] = "ywesee inTest";
			}
			for (int i=0; i<working_dir.length; ++i) {
				// Set working directory
				ftp_client.changeWorkingDirectory(working_dir[i]);
				int reply = ftp_client.getReplyCode();
				if (!FTPReply.isPositiveCompletion(reply)) {
					ftp_client.disconnect();
					System.err.println("FTP server refused connection.");
					return;
				}
				// Get list of filenames
				FTPFile[] ftpFiles = ftp_client.listFiles();
				if (ftpFiles!=null && ftpFiles.length>0) {
					// ... then download all csv files
					for (FTPFile f : ftpFiles) {
						String remote_file = f.getName();
						if (remote_file.endsWith("csv") || (remote_file.endsWith("txt") && !remote_file.startsWith("_"))) {
							String local_file = remote_file;
							if (remote_file.equals("Artikelstamm.csv"))
								local_file = Constants.CSV_FILE_DISPO_ZR;
							if (remote_file.equals("Artikelstamm_Vollstamm.csv"))
								local_file = Constants.CSV_FILE_FULL_DISPO_ZR;
							if (remote_file.equals("Artikelstamm_Voigt.csv"))
								local_file = Constants.CSV_FILE_VOIGT_ZR;
							if (remote_file.equals("direktsubstitution.csv"))
								local_file = Constants.CSV_FILE_DIRECT_SUBST_ZR;
							if (remote_file.equals("Nota.csv"))
								local_file = Constants.CSV_FILE_NOTA_ZR;
							if (remote_file.equals("Vollstamm_Galenic_Form_Mapping_by_Code.txt"))
								local_file = Constants.MAP_GALENIC_CODES_ZR;

								if (download_option.equals("quick"))
								continue;

							OutputStream os = new FileOutputStream(Constants.DIR_ZURROSE + "/" + local_file);
							if (test_mode_on) {
								System.out.print("- Downloading " + remote_file + " from test server " + fs + "... ");
							} else {
								System.out.print("- Downloading " + remote_file + " from server " + fs + "... ");
							}
							boolean done = ftp_client.retrieveFile(remote_file, os);
							if (done)
								System.out.println("success.");
							else
								System.out.println("error.");
							os.close();
						}
					}
				}
			}
		} catch (IOException ex) {
			System.out.println("Error: " + ex.getMessage());
			ex.printStackTrace();
		} finally {
			try {
				if (ftp_client.isConnected()) {
					ftp_client.logout();
					ftp_client.disconnect();
				}
			} catch (IOException ex) {
				ex.printStackTrace();
			}
		}
	}

	public void downDesitin() {
		String fl = "";
		String fp = "";
		String fs = "";
		try {
			FileInputStream access = new FileInputStream(Constants.DIR_DESITIN + "/access.ami.csv");
			BufferedReader br = new BufferedReader(new InputStreamReader(access, "UTF-8"));
			String line;
			while ((line=br.readLine()) !=null ) {
				// Semicolon is used as a separator
				String[] gln = line.split(";");
				if (gln.length>2) {
					if (gln[0].equals("ftp_amiko")) {
						fl = gln[0];
						fp = gln[1];
						fs = gln[2];
					}
				}
			}
			br.close();
		} catch(Exception e) {
			e.printStackTrace();
		}

		FTPClient ftp_client = new FTPClient();
		try {
			ftp_client.connect(fs, 21);
			ftp_client.login(fl, fp);
			ftp_client.enterLocalPassiveMode();
			ftp_client.setFileType(FTP.BINARY_FILE_TYPE);

			System.out.println("- Connected to server " + fs + "...");

			// Set working directory
			String working_dir = "ywesee_in";
			ftp_client.changeWorkingDirectory(working_dir);
			int reply = ftp_client.getReplyCode();
			if (!FTPReply.isPositiveCompletion(reply)) {
				ftp_client.disconnect();
				System.err.println("FTP server refused connection.");
				return;
			}
			// Get list of filenames
			FTPFile[] ftpFiles = ftp_client.listFiles();
			if (ftpFiles!=null && ftpFiles.length>0) {
				// ... then download all csv files
				for (FTPFile f : ftpFiles) {
					String remote_file = f.getName();
					if (remote_file.endsWith("csv")) {
						String local_file = remote_file;
						if (remote_file.startsWith("Kunden"))
							local_file = Constants.FILE_CUST_DESITIN;
						if (remote_file.startsWith("Artikel"))
							local_file = Constants.FILE_ARTICLES_DESITIN;
						OutputStream os = new FileOutputStream(Constants.DIR_DESITIN + "/" + local_file);
						System.out.print("- Downloading " + remote_file + " from server " + fs + "... ");
						boolean done = ftp_client.retrieveFile(remote_file, os);
						if (done)
							System.out.println("success.");
						else
							System.out.println("error.");
						os.close();
					}
				}
			}
		} catch (IOException ex) {
			System.out.println("Error: " + ex.getMessage());
			ex.printStackTrace();
		} finally {
			try {
				if (ftp_client.isConnected()) {
					ftp_client.logout();
					ftp_client.disconnect();
				}
			} catch (IOException ex) {
				ex.printStackTrace();
			}
		}
	}

	/*
	 *  fix for exception
	 *  javax.net.ssl.SSLHandshakeException: sun.security.validator.ValidatorException:
	 *  PKIX path building failed: sun.security.provider.certpath.SunCertPathBuilderException:
	 *  unable to find valid certification path to requested target
	 */
	private void setNoValidation() throws Exception {
		// Create a trust manager that does not validate certificate chains
		TrustManager[] trustAllCerts = new TrustManager[] { new X509TrustManager() {
			@Override
			public java.security.cert.X509Certificate[] getAcceptedIssuers() {
				return null;
			}

			@Override
			public void checkClientTrusted(X509Certificate[] certs, String authType) {
				// Do nothing
			}

			@Override
			public void checkServerTrusted(X509Certificate[] certs,	String authType) {
				// Do nothing
			}
		} };

		// Install the all-trusting trust manager
		SSLContext sc = SSLContext.getInstance("SSL");
		sc.init(null, trustAllCerts, new java.security.SecureRandom());
		HttpsURLConnection.setDefaultSSLSocketFactory(sc.getSocketFactory());

		// Create all-trusting host name verifier
		HostnameVerifier allHostsValid = new HostnameVerifier() {
			@Override
			public boolean verify(String hostname, SSLSession session) {
				return true;
			}
		};

		// Install the all-trusting host verifier
		HttpsURLConnection.setDefaultHostnameVerifier(allHostsValid);
	}

	private void unzipToTemp(File dst) {
		try {
			ZipInputStream zin = new ZipInputStream(new FileInputStream(dst));
			String workingDir = "./downloads/tmp" + File.separator + "unzipped_tmp";
			byte buffer[] = new byte[4096];
			int bytesRead;

			ZipEntry entry = null;
			while ((entry = zin.getNextEntry()) != null) {
				String dirName = workingDir;

				int endIndex = entry.getName().lastIndexOf(File.separatorChar);
				if (endIndex != -1) {
					dirName += entry.getName().substring(0, endIndex);
				}

				File newDir = new File(dirName);
				// If the directory that this entry should be inflated under does not exist, create it
				if (!newDir.exists() && !newDir.mkdir()) {
					throw new ZipException("Could not create directory " + dirName + "\n");
				}

				// Copy data from ZipEntry to file
				FileOutputStream fos = new FileOutputStream(workingDir + File.separator + entry.getName());
				while ((bytesRead = zin.read(buffer)) != -1) {
					fos.write(buffer, 0, bytesRead);
				}
				fos.close();
			}
			zin.close();
		} catch (IOException e) {
			e.printStackTrace();
		}
	}

	private long writeToFile(String stringToWrite, String filename) {
		try {
			File wfile = new File(filename);
			if (!wfile.exists())
				wfile.createNewFile();
			BufferedWriter bw = new BufferedWriter
					(new OutputStreamWriter(new FileOutputStream(wfile.getAbsoluteFile()),"UTF-8"));
			bw.write(stringToWrite);
			bw.close();
			return wfile.length();
		} catch (IOException e) {
			e.printStackTrace();
		}
		return 0;
	}

	private String getStringFromDoc(Document doc)    {
		DOMImplementationLS domImplementation = (DOMImplementationLS) doc.getImplementation();
		LSSerializer lsSerializer = domImplementation.createLSSerializer();
		return lsSerializer.writeToString(doc);
	}

	private String prettyFormat(String input) {
		try {
			Source xmlInput = new StreamSource(new StringReader(input));
			StringWriter stringWriter = new StringWriter();
			StreamResult xmlOutput = new StreamResult(stringWriter);
			Transformer transformer = TransformerFactory.newInstance().newTransformer();
			transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
			transformer.setOutputProperty(OutputKeys.INDENT, "yes");
			transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
			transformer.transform(xmlInput, xmlOutput);
			return xmlOutput.getWriter().toString();
		} catch (Exception e) {
			throw new RuntimeException(e); // simple exception handling, please review it
		}
	}

	private String prettyFormatSoapXml(SOAPMessage soap) {
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			soap.writeTo(out);
			String msg = new String(out.toByteArray());
			return prettyFormat(msg);
		} catch(SOAPException | IOException e) {
			return "";
		}
	}
}
