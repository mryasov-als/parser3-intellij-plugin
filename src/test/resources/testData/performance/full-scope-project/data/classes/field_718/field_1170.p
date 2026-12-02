# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий


@CLASS
field_1170


@field_283[text;field_28][field_1173;field_1174;field_1175;field_1176;s;h;field_1177;field_1178;i;field_1179;field_1180;field_1181;field_1182;field_1183]
$field_28[^hash::create[$field_28]]
$field_28[^field_28.union[
	$.limit(1248)
	$.field_1184(5)
]]
^if(!$self.field_1185){
	^self.field_1186[]
}
# Тестовый комментарий
^if(^text.length[] > $field_28.limit){
	$field_1174(^math:floor($field_28.limit / $field_28.field_1184))
	$field_1175(^math:floor((^text.length[] - $field_28.limit) / $field_28.field_1184))
	$field_1187(^math:floor(1249 / $field_28.field_1184))
	^if($field_1175 > $field_1187){$field_1175($field_1187)}
# Тестовый комментарий
	^for[i](0;$field_28.field_1184 - 1){
		$field_1173[${field_1173}^text.match[^^.{^eval($i * $field_1175)}(.{${field_1174}}).*][]{${match.1}}]
# Тестовый комментарий
	}
	$text[$field_1173]
}
$field_1176[^hash::create[]]
^self.type.foreach[s;h]{
	$field_1177[^text.match[$h.field_1188]]
	$field_1176.$s(^if($field_1177){^field_1177.count[]}{0})
}
$field_1178[^table::create{i	field_760	field_1179	field_1183}]
$i(0)
$field_1180(0)
$field_1181(false)
^self.field_1178.foreach[s;h]{
	$field_1179($field_1176.[$h.type])
	$field_1177[^text.match[$h.field_1189]]
	^if($field_1179 || $field_1177){
		^if($field_1177){
			^field_1179.inc(^field_1177.count[])
		}
		^if($field_1180 <= $field_1179){
			^if(($field_1179 - $field_1180) / $field_1179 <= 0.01){
				$field_1181(true)
			}
			$field_1180($field_1179)

			$field_1183(0)
			^if(def $h.field_1182){
				$field_1182[^text.match[$h.field_1182]]
				^if($field_1182){
					$field_1183(^field_1182.count[])
				}
			}

			^field_1178.append{$i	$s	$field_1179	$field_1183}
			^i.inc[]
		}
	}
}
^if($field_1181){
	^field_1178.sort($field_1178.field_1179)[desc]
	$max[$field_1178.fields]
	^field_1178.menu{
		^if($max.field_1179 > $field_1178.field_1179){
			$field_917(($max.field_1179 - $field_1178.field_1179) / $max.field_1179)
		}{
			^if($field_1178.field_1179 > $max.field_1179){
				$field_917(($field_1178.field_1179 - $max.field_1179) / $field_1178.field_1179)
			}{
				$field_917(0)
			}
		}
		^if($field_917 <= 0.01){
# Тестовый комментарий
			^if(
				$max.field_1183 < $field_1178.field_1183
				|| (
					$max.field_1183 == $field_1178.field_1183
					&& $max.i > $field_1178.i
				)
			){
				$max[$field_1178.fields]
			}
		}
	}
	$result[$max.field_760]
}{
	^field_1178.sort($field_1178.field_1179 + ^self.field_1178._count[] - $field_1178.i)[desc]
	$result[$field_1178.field_760]
}
# Тестовый комментарий
# Тестовый комментарий


@field_1186[][s;h;t]
$self.field_1185(true)
^self.field_601[]
^self.type.foreach[s;h]{
	$h.upper[$h.field_1190]
	$self.field_1191[${self.field_1191}$h.field_1190]

	$h.lower[$h.field_1192]
	$self.field_1193[${self.field_1193}$h.field_1192]

	$h.field_758[${h.field_1190}$h.field_1192]
	$h.field_1188[^regex::create[[$h.field_758]][g]]
}
^self.field_1178.foreach[s;h]{
	$h.upper[${self.type.[$h.type].field_1190}$h.field_1194]
	$self.type.[$h.type].upper[${self.type.[$h.type].upper}$h.field_1194]
	$self.field_1191[${self.field_1191}$h.field_1194]

	$h.lower[${self.type.[$h.type].field_1192}$h.field_1195]
	$self.type.[$h.type].lower[${self.type.[$h.type].lower}$h.field_1195]
	$self.field_1193[${self.field_1193}$h.field_1195]

	$h.field_1196[${h.field_1194}$h.field_1195]
	$h.field_1189[^regex::create[[$h.field_1196]][g]]

}

$t[^self.field_1193.match[(.)][g]]
$t[^t.hash[1;$.distinct(true)]]
$self.field_1193[^t.foreach[s;h]{$s}]

$t[^self.field_1191.match[(.)][g]]
$t[^t.hash[1;$.distinct(true)]]
$self.field_1191[^t.foreach[s;h]{$s}]

$self.field_1177[${self.field_1191}$self.field_1193]
$self.field_1197[^regex::create[[${self.field_1177}field_1198’′']]]
# Тестовый комментарий


@field_601[]
$self.type[
	$.field_1199[
		$.field_1190[TestType_1200]
		$.field_1192[field_1201]
	]
	$.field_1202[
		$.field_1190[TestType_1203]
		$.field_1192[field_1204]
	]
]
$self.field_1178[
	$.field_1205[$.name[TestType_1206] $.type[field_1199] $.field_1194[TestType_1207] $.field_1195[field_1208]
		$.field_1182[^regex::create[(?:\s|^^)(field_116|field_92|field_1209|field_1210|field_104|field_1211|field_1212|field_109|field_1213|field_1214|field_120|field_1215|field_1216|field_1217|field_1218|field_1219|field_1220|field_96|field_1221|field_107)(\s|^$)][field_119]]]
	$.field_1222[$.name[TestType_1223] $.type[field_1202] $.field_1194[TestType_1224] $.field_1195[field_1225]
		$.field_1182[^regex::create[(?:\s|^^)(field_1226|field_391|and|field_407|a|in|i|is|field_333|field_1227|as|for|field_1228|field_1229|field_1230|on|not|by|or|field_1231)(\s|^$)][field_119]]]
	$.field_576[$.name[TestType_1232] $.type[field_1202] $.field_1194[TestType_1233] $.field_1195[field_1234]
		$.field_1182[^regex::create[(?:\s|^^)(field_1235|field_164|field_1236|y|field_1237|field_1222|a|field_1238|field_1239|field_1240|field_353|field_576|field_1241|field_1242|field_1243|field_239|field_1244|field_1245|field_1246|field_1247)(\s|^$)][field_119]]]
	$.field_1248[$.name[TestType_1249] $.type[field_1202] $.field_1194[TestType_1250] $.field_1195[field_1251]
		$.field_1182[^regex::create[(?:\s|^^)(field_1235|field_1236|field_1252|field_1253|le|field_1254|l'|field_865|field_1255|field_1239|d'|field_1222|field_1256|field_1257|field_1258|field_1259|field_1260|field_1237|field_1261|field_1262)(\s|^$)][field_119]]]
	$.field_1235[$.name[TestType_1263] $.type[field_1202] $.field_1194[TestType_1264] $.field_1195[field_1265]
		$.field_1182[^regex::create[(?:\s|^^)(field_1266|field_1267|field_1268|field_1269|in|field_1270|field_1271|field_1272|field_1273|field_1274|field_1255|field_1275|field_1276|field_1277|field_1278|field_1279|field_1280|field_1281|field_1282|field_576)(\s|^$)][field_119]]]
	$.field_1283[$.name[TestType_1284] $.type[field_1202] $.field_1194[TestType_1285] $.field_1195[field_1286]
		$.field_1182[^regex::create[(?:\s|^^)(field_1235|e|a|o|field_1237|field_1287|field_1288|field_1289|field_1290|field_1291|em|field_1240|field_1292|field_353|as|com|field_1293|field_1243|field_744|field_1294)(\s|^$)][field_119]]]
	$.field_333[$.name[TestType_1295] $.type[field_1202] $.field_1194[TestType_1296] $.field_1195[field_1297]
		$.field_1182[^regex::create[(?:\s|^^)(e|field_1298|field_1236|field_1299|field_1254|a|field_1239|in|field_1300|field_1301|i|field_1302|l\'|field_1242|le|field_1303|field_1288|field_239|field_1304|field_1305)(\s|^$)][field_119]]]
	$.tr[$.name[TestType_1306] $.type[field_1202] $.field_1194[TestType_1307] $.field_1195[field_1308]]
	$.field_1309[$.name[TestType_1310] $.type[field_1202] $.field_1194[TestType_1311] $.field_1195[field_1312]
		$.field_1182[^regex::create[(?:\s|^^)(i|w|field_1292|field_1313|z|field_1314|field_1287|o|a|field_407|field_1315|field_1316|field_1317|field_1318|field_1319|field_1320|field_1321|field_1322|field_1323|field_1269)(\s|^$)][field_119]]]
	$.field_1324[$.name[TestType_1325] $.type[field_1202] $.field_1194[TestType_1326] $.field_1195[field_1327]]
	$.field_1328[$.name[TestType_1329] $.type[field_1202] $.field_1194[TestType_1330] $.field_1195[field_1331]
		$.field_1182[^regex::create[(?:\s|^^)(field_1332|field_1235|field_1333|field_1240|field_1334|field_1335|o|a|field_1236|field_1336|field_1337|field_1014|field_1338|field_1262|field_1239|field_1339|field_1340|i|field_164|field_1341)(\s|^$)][field_119]]]
	$.field_1342[$.name[TestType_1343] $.type[field_1202] $.field_1194[TestType_1344] $.field_1195[field_1345]]
	$.field_1346[$.name[TestType_1347] $.type[field_1199] $.field_1194[TestType_1348] $.field_1195[field_1349]
		$.field_1182[^regex::create[(?:\s|^^)(field_1209|i|field_1210|field_1350|field_1351|field_92|field_1352|field_1212|field_1353|field_1354|field_1355|field_1356|field_1357|field_1358|field_1359|field_1360|field_1361|field_96|field_1362|field_1363)(\s|^$)][field_119]]]
	$.field_1364[$.name[TestType_1365] $.type[field_1202] $.field_1194[TestType_1366] $.field_1195[field_1367]
		$.field_1182[^regex::create[(?:\s|^^)(a|field_1240|field_1368|field_407|field_1292|v|field_1301|field_1316|field_1369|field_1323|o|field_1370|field_1371|field_1321|field_1372|s|by|field_1373|z|field_1374)(\s|^$)][field_119]]]
	$.field_1375[$.name[TestType_1376] $.type[field_1202] $.field_1194[TestType_1377] $.field_1195[field_1378]]
	$.field_353[$.name[TestType_1379] $.type[field_1202] $.field_1194[TestType_1380] $.field_1195[field_1381]]
	$.field_1382[$.name[TestType_1383] $.type[field_1199] $.field_1194[TestType_1384] $.field_1195[field_1385]
		$.field_1182[^regex::create[(?:\s|^^)(field_1210|field_116|field_1360|field_1386|field_1387|field_92|field_1388|field_104|field_1389|field_120|field_1390|field_1391|field_1392|field_1393|field_1209|field_1357|field_1355|field_1394|field_1395|field_1396)(\s|^$)][field_119]]]
	$.field_1397[$.name[TestType_1398] $.type[field_1202] $.field_1194[TestType_1399] $.field_1195[field_1400]]
	$.field_613[$.name[TestType_1401] $.type[field_1199] $.field_1194[TestType_1402] $.field_1195[field_1403]
		$.field_1182[^regex::create[(?:\s|^^)(field_1404|field_1353|field_1210|field_1405|field_1209|field_1350|field_1406|field_1407|field_1408|field_1409|field_1354|field_1212|field_1410|field_1386|field_1411|field_1360|field_1412|field_1413|field_1414|field_1359)(\s|^$)][field_119]]]
	$.field_1415[$.name[TestType_1416] $.type[field_1202] $.field_1194[TestType_1417] $.field_1195[field_1418]]
	$.field_1419[$.name[TestType_1420] $.type[field_1202] $.field_1194[TestType_1421] $.field_1195[field_1422]]
	$.hr[$.name[TestType_1423] $.type[field_1202] $.field_1194[TestType_1424] $.field_1195[field_1425]]
	$.field_1426[$.name[TestType_1427] $.type[field_1199] $.field_1194[TestType_1428] $.field_1195[field_1429]
		$.field_1182[^regex::create[(?:\s|^^)(field_1430|field_1431|field_1432|field_1433|field_1386|field_1434|field_1435|field_1436|field_1437|field_1438|field_1439|field_1440|field_1441|field_1359|field_1442|field_1443|field_1444|field_1445|field_1446|field_1447)(\s|^$)][field_119]]]
# Тестовый комментарий
	$.lt[$.name[TestType_1452] $.type[field_1202] $.field_1194[TestType_1453] $.field_1195[field_1454]]
	$.field_1455[$.name[TestType_1456] $.type[field_1202] $.field_1194[TestType_1457] $.field_1195[field_1458]
		$.field_1182[^regex::create[(?:\s|^^)(field_1239|field_1459|field_1460|field_1461|field_1462|field_353|field_1260|field_407|field_1463|field_1464|field_1465|field_1466|field_1467|field_1468|var|field_1469|field_1470|field_1471|field_1472|field_1319)(\s|^$)][field_119]]]
	$.field_1288[$.name[TestType_1473] $.type[field_1202] $.field_1194[TestType_1380] $.field_1195[field_1381]]
	$.field_1474[$.name[TestType_1475] $.type[field_1202] $.field_1194[TestType_1476] $.field_1195[field_1477]]
	$.field_1253[$.name[TestType_1478] $.type[field_1202] $.field_1194[TestType_1479] $.field_1195[field_1480]]
	$.field_1481[$.name[TestType_1482] $.type[field_1199] $.field_1194[TestType_1483] $.field_1195[field_1484]]
# Тестовый комментарий
	$.field_1489[$.name[TestType_1490] $.type[field_1202] $.field_1194[TestType_1491] $.field_1195[field_1492]]
# Тестовый комментарий
# Тестовый комментарий
	$.field_1500[$.name[TestType_1501] $.type[field_1202] $.field_1194[TestType_1502] $.field_1195[field_1503]]
	$.field_164[$.name[TestType_1504] $.type[field_1202] $.field_1194[TestType_1505] $.field_1195[field_1506]]

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
	$.field_1518[$.name[TestType_1519] $.type[field_1199] $.field_1194[TestType_1520] $.field_1195[field_1521]]
	$.field_1291[$.name[TestType_1522] $.type[field_1199] $.field_1194[TestType_1523] $.field_1195[field_1524]]
# Тестовый комментарий
# Тестовый комментарий
	$.field_1532[$.name[TestType_1533] $.type[field_1199] $.field_1194[TestType_1534] $.field_1195[field_1535]]
# Тестовый комментарий
# Тестовый комментарий
]
# Тестовый комментарий
