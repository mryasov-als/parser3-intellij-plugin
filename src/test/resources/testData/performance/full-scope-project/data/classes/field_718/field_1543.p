# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий


@CLASS
field_1543


@process[text;field_28]
^if($env:REQUEST_URI ne "/field_1546/field_1547/"){
# Тестовый комментарий
# Тестовый комментарий
}
^if(def $text){
	^if(!$self.field_1185){
		^self.field_1186[]
	}
	^self.field_1551[$field_28]

	$self.text[^#0A^taint[field_1552;$text]^#0A]
	^self.clear[field_1186]


	^self.field_1553[]
	^self.clear[field_1554 html]

	^self.field_1555[$field_28]
	^self.clear[field_28 by field_1556]

	^self.field_1557[]
	^self.clear[pre process]

# Тестовый комментарий
# Тестовый комментарий

	^self.field_1559[]
	^self.clear[field_1560 field_750]

	^self.field_1561[]
	^self.clear[field_1562 process]

	^if(def $self.field_28.field_1563 && !$self.field_28.field_1564){
		^self.field_1565[$self.field_28.field_1563][$self.field_28.field_1566]
		^self.clear[field_1560 field_1567]
	}

	^self.field_1568[]
	^self.clear[field_34 process]

	^self.field_1569[]
	^self.clear[return html]

# Тестовый комментарий
# Тестовый комментарий
	$text[^self.text.match[(^^^#0A|^#0A^$)][g][]]
}
$result[$text]
# Тестовый комментарий


@field_1551[field_28]
$self.memory($status:memory.used)

$self.field_28[^hash::create[$field_28]]
$self.field_28[^self.field_28.union[
	$.memory(1250)

	$.field_1572(0)
	$.field_1573(1)
	$.field_1574(1)
	$.field_1575(1)

	$.field_1576(false)
	$.field_1577(2)

	$.field_1578(false)
	$.field_1579(true)
	$.field_1580(true)

	$.field_1581(true)
	$.field_1582(true)
	$.field_1583(true)
	$.field_1584(true)
	$.field_1585(true)
	$.field_1586(false)

	$.field_1587(false)

	$.field_1588(false)
	$.field_1589(2)
	$.field_796(true)
	$.field_1590(true)

	$.field_1591(false)

	$.field_1564(false)
]]
# Тестовый комментарий


@field_1553[][s]
$self.field_751[^hash::create[]]
$self.field_1592(0)

# Тестовый комментарий
^self.replace[(</[field_746][field_746\d]*>)(?=<(?:p|h[field_1596]|div|li|dd|pre|[field_1597]r|field_776|field_762|field_785|t[field_742]|form|field_1598|field_1599|field_1600|field_1601|field_1602|field_1603|field_1604|field_1605|field_1606|menu|field_1607)(?:\s+[^^>]*)?>)][field_119]{$match.1 }

# Тестовый комментарий
^self.replace[((?:<\!--(?:[^^-]|(?:-[^^-]))*-->)|(?:<%[^^%]*%>))][g]{$self.field_751.[$self.field_1592][${match.1}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]}

# Тестовый комментарий
^self.replace[(<\!\^#5BTestType_1610\^#5B)((?:[^^\^#5D]|(?:\^#5D[^^\^#5D]))*)(\^#5D\^#5D>)][g]{$self.field_751.[$self.field_1592][${match.1}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]${match.2}$self.field_751.[$self.field_1592][${match.3}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]}

# Тестовый комментарий
^self.field_1612[(<(style|script|field_238|var|field_251|pre|field_808)(?:\s[^^>]*)?>(?:[^^<]*|.*?)</\2>)][field_119]{$self.field_751.[$self.field_1592][${match.1}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]}

# Тестовый комментарий
^if(!$self.field_28.field_1588){
	^self.replace[<field_796(?:\s+[^^>]*)?>][g][]
	^self.replace[<\/field_796>][g][]
}

# Тестовый комментарий
^self.replace[([^^\n])(<([field_746]+)([^^>]*)?>)][field_119]{${match.1}$s[^if(def $field_719:field_751.all.[$match.3] && $field_719:field_751.all.[$match.3].field_245 || $match.3 eq br){^#0A}]${s}$self.field_751.[$self.field_1592][${s}${match.2}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]}

# Тестовый комментарий
^self.replace[((<[!?\/field_746][^^>]*>)+)][field_119]{$self.field_751.[$self.field_1592][${match.1}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]}

$self.text[^field_719:field_727[$self.text]]
$self.text[^field_719:field_727[$self.text][$.group[field_729]]]

# Тестовый комментарий
^self.replace[((?:&#\d+^;\s*)+)][g]{$self.field_751.[$self.field_1592][${match.1}]${self.p.field_1608}${self.field_1592}${self.p.field_1609}^self.field_1592.inc[]}

$result[]
# Тестовый комментарий


@field_1555[field_28][field_1556]
$field_1556[^if($field_28 && def $field_28.field_1556){$field_28.field_1556}{^field_1170:field_283[$self.text]}]
$self.field_28[^hash::create[$self.field_28]]
^self.field_28.add[
	$.field_1556[$field_1556]

	^switch[$field_1556]{
		^case[field_1199;field_1205;field_613;field_1346;field_1382;field_1455;field_1426;field_1481;field_1518;field_1291;field_1532]{
			^rem{Тестовый комментарий:  TestType_1206 TestType_1401 TestType_1347 TestType_1383 TestType_1456 TestType_1427 TestType_1482 TestType_1519 TestType_1522 TestType_1533 }
			$.field_1563[field_822 field_833]
			$.field_1566[field_811 field_823]
		}
		^case[field_1248;field_1283;field_576;field_164;field_1334]{
			^rem{Тестовый комментарий:  TestType_1249 TestType_1284 TestType_1232 TestType_1504 TestType_1615 }
			$.field_1563[field_822 field_833]
			$.field_1566[field_823 field_834]
		}
		^case[field_1489;field_333;tr]{
			^rem{Тестовый комментарий:  TestType_1490 TestType_1295 TestType_1306 }
			$.field_1563[field_822 field_833]
			$.field_1566[field_824 field_836]
		}
		^case[field_1364;lt;field_1415;field_1474;field_1328;field_1309;field_1324;field_1253;hr]{
			^rem{Тестовый комментарий:  TestType_1365 TestType_1452 TestType_1416 TestType_1475 TestType_1329 TestType_1310 TestType_1325 TestType_1478 TestType_1423 }
			$.field_1563[field_811 field_834]
			$.field_1566[field_839 field_837]
		}
		^case[field_1235;field_1288]{
			^rem{Тестовый комментарий:  TestType_1263 TestType_1473 }
			$.field_1563[field_833 field_822]
			$.field_1566[field_836 field_824]
		}
		^case[field_1375]{
			^rem{Тестовый комментарий:  TestType_1376 }
			$.field_1563[field_811 field_834]
			$.field_1566[field_833 field_822]
		}
		^case[field_353]{
			^rem{Тестовый комментарий:  TestType_1379 }
			$.field_1563[field_822 field_833]
			$.field_1566[field_837 field_837]
		}
		^case[field_1397;field_1342]{
			^rem{Тестовый комментарий:  TestType_1398 TestType_1343 }
			$.field_1563[field_834 field_834]
			$.field_1566[field_837 field_837]
		}
		^case[field_1202;field_1222;field_1500;field_1419;id;field_1471;th;field_1616]{
			^rem{Тестовый комментарий:  TestType_1223 TestType_1501 TestType_1420 TestType_1617 TestType_1618 TestType_1619 TestType_1620 }
			$.field_1563[field_823 field_834]
			$.field_1566[field_825 field_837]
		}
	}
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
]
^self.field_28.add[^hash::create[$field_28]]
^if(^self.field_28.field_1589.int(0) < 1){
	$self.field_28.field_796(false)
}
$result[]
# Тестовый комментарий


@field_1557[]
# Тестовый комментарий
^if(def $self.field_28.field_1563 && !$self.field_28.field_1564){
# Тестовый комментарий
	^self.replace[[″«»“”„‹›]][g]{"}
}

# Тестовый комментарий
^if(!$self.field_28.field_1576){
	^self.replace[${self.e.field_750.0}][g]{^#20}
}

# Тестовый комментарий
^if(!$self.field_28.field_1591){
	^self.replace[([^#C2^#96^#C2^#97–—]|(^^|[^^-])--(?!\s*-))][g]{${match.2}—}
}

# Тестовый комментарий
^if($self.field_28.field_1578){
	^self.replace[\field_1632+][g]{^#20}
}
^if($self.field_28.field_1579){
	^self.replace[^#20{2,}][g]{^#20}
	^self.replace[(^^|\n)^#20+][g]{${match.1}}
}

# Тестовый комментарий
^if($self.field_28.field_1582){
	^self.replace[\+\-][g]{${self.e.field_829.0}}
}
^if($self.field_28.field_1581){
	^self.replace[\([field_1635]\)][field_119]{${self.e.copy.0}}
}
^if($self.field_28.field_1583){
	^self.replace[\(r\)][field_119]{${self.e.field_835.0}}
}
^if($self.field_28.field_1584){
	^self.replace[(\TestType_583)\(field_1636\)][field_119]{${match.1}${self.e.field_848.0}}
}
^if($self.field_28.field_1586){
	^self.replace[([^^\.]|^^)\.{3,3}(?=[^^\.]|^$)][g]{${match.1}${self.e.field_821.0}}
}{
	^self.replace[${self.e.field_821.0}][g]{...}
}
^if($self.field_28.field_1585){
	^self.replace[(\d${self.p.field_1637})^#20?(${self.p.field_1637})[field_1638](${self.p.field_1637})^#20?(${self.p.field_1637}\d)][g]{${match.1}${match.2}${self.e.field_847.0}${match.3}${match.4}}
}

# Тестовый комментарий
^self.replace[(${self.p.field_1177}{2})(')(?=${self.p.field_1177}{0,2}${self.p.field_1640})][g]{${match.1}${self.e.field_837.0}}

# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
^self.replace[(\n${self.p.field_1637}\s*${self.p.field_1637}\s*|${self.p.field_1641}^#20${self.p.field_1637})[\-\—](${self.p.field_1637})^#20][g]{${match.1}${self.e.field_749.0}${match.2}${self.e.field_750.0}}
# Тестовый комментарий
^self.replace[(${self.p.field_1642}${self.p.field_1643})^#20(${self.p.field_1637})[\-\—](?=${self.p.field_1637}^#20)][g]{${match.1}${self.e.field_750.0}${match.2}${self.e.field_749.0}}
$result[]
# Тестовый комментарий


@field_1558[][r]
^if($self.field_28.field_796 && !$self.field_28.field_1587){
	^self.field_1592.inc[]
	$self.field_751.[$self.field_1592][<field_796>]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
	^self.replace[(\s|^^)(${self.p.field_1645}(?:${self.p.field_633}[\-\—]${self.p.field_633}|${self.p.field_1648}\—${self.p.field_1648}))(?=${self.p.field_1640})][field_119]{${match.1}${self.p.field_1608}${self.field_1592}${self.p.field_1609}${match.2}}
# Тестовый комментарий
	^self.replace[(\s|^^)(${self.p.field_1645}(?:${self.p.field_633}|${self.p.field_1648})-${self.p.field_1177}+)(?=${self.p.field_1640})][field_119]{${match.1}${self.p.field_1608}${self.field_1592}${self.p.field_1609}${match.2}}
}
# Тестовый комментарий
^if($self.field_28.field_1590 && !$self.field_28.field_1587){
	^self.field_1592.inc[]
	$self.field_751.[$self.field_1592][<field_796 class="field_1651">]
# Тестовый комментарий
	$r[^regex::create[(\d\-\d+\-\d|\+(?:\d^#20?){11})]]
	^self.replace[(\s|^^)(${self.p.field_1645}\+?(?:\d(?:[\-\^#28\^#29^#20]*|${self.p.field_1637})){5,11})(?=${self.p.field_1640})][g]{${match.1}^if(^match.2.match[$r]){${self.p.field_1608}${self.field_1592}${self.p.field_1609}^match.2.match[^#20][g][${self.e.field_750.0}]}{${match.2}}}
}
$result[]
# Тестовый комментарий


@field_1559[]
# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
^self.replace[(\d${self.p.field_1637})^#20(?=${self.p.field_1637}\d{3}${self.p.field_1640})][g]{${match.1}${self.e.field_750.0}}

# Тестовый комментарий
^self.replace[(\TestType_583)^#20(?=${self.p.field_1645}${self.p.field_1654}${self.p.field_1640})][g]{${match.1}&field_600^;}

# Тестовый комментарий
^self.replace[([№§]${self.p.field_1637})^#20?(?=${self.p.field_1637}(?:${self.p.field_633}|${self.p.field_1648}))][g]{${match.1}${self.e.field_750.0}}

# Тестовый комментарий
^self.replace[^#20([\/\|])^#20][g]{${self.e.field_750.0}${match.1}^#20}

# Тестовый комментарий
^self.replace[((?:${self.p.field_633}|${self.p.field_1648})${self.p.field_1662})^#20(?=${self.p.field_1637}(${self.p.field_1177}+${self.p.field_1663}|${self.p.field_1664}{2}|${self.p.field_1177}+\/|(?!${self.p.field_1665}${self.p.field_1640})${self.p.field_1177}{1,${self.field_28.field_1577}}${self.p.field_1640}))][g]{${match.1}&field_600^;}

# Тестовый комментарий
^self.replace[(${self.p.field_1667}${self.p.field_1664}${self.p.field_1668}*${self.p.field_1662})^#20(?=${self.p.field_1662}\d{1,${self.field_28.field_1577}}(?:${self.p.field_1669}|${self.p.field_1667}${self.p.field_1664}))][g]{${match.1}&field_600^;}

# Тестовый комментарий
^self.replace[(${self.p.field_1667}${self.p.field_1668}+${self.p.field_1662})^#20(?=${self.p.field_1662}(?:${self.p.field_1664}${self.p.field_1177}{0,^eval(${self.field_28.field_1577} - 1)}${self.p.field_1672}(?=${self.p.field_1637}${self.p.field_1668})|${self.p.field_1668}{1,${self.field_28.field_1577}}(?:${self.p.field_1663}|${self.p.field_1673})))][g]{${match.1}&field_600^;}

# Тестовый комментарий
^self.replace[(${self.p.field_1667}${self.p.field_1642}+${self.p.field_1662})^#20(?=${self.p.field_1662}(?:${self.p.field_1642}{1,${self.field_28.field_1577}}(?:${self.p.field_1640}^$|${self.p.field_1673}|${self.p.field_1663}${self.p.field_1645}${self.p.field_1668})))][g]{${match.1}&field_600^;}

# Тестовый комментарий
^self.replace[(${self.p.field_1664}${self.p.field_1668}+${self.p.field_1662})^#20(${self.p.field_1637}${self.p.field_1664}${self.p.field_1662}\.${self.p.field_1662})(?:^#20(${self.p.field_1637}${self.p.field_1664}${self.p.field_1662}\.${self.p.field_1662}))?(?=${self.p.field_1663}|${self.p.field_1637}(?:\s*\n|\s+${self.p.field_1645}${self.p.field_1668}))][g]{${match.1}&field_600^;${match.2}^if(def ${match.3}){&field_600^;${match.3}}}

# Тестовый комментарий
^self.replace[(?<=\s|${self.e.field_750.0})(${self.p.field_1645}${self.p.field_1642}{1,$self.field_28.field_1577}(?!(?<=\d)${self.p.field_1662}^#20${self.p.field_1645}\d)${self.p.field_1662})^#20(?=${self.p.field_1645}${self.p.field_1642})][g]{${match.1}${self.e.field_750.0}}

# Тестовый комментарий
^self.replace[((?:\n\s*|${self.p.field_1678}${self.p.field_1663}|${self.p.field_1679}|${self.p.field_1667}${self.p.field_1668}+${self.p.field_1640})${self.p.field_1645}${self.p.field_1664}${self.p.field_1662}\.${self.p.field_1662})^#20(?:(${self.p.field_1637}${self.p.field_1664}${self.p.field_1662}\.${self.p.field_1662})^#20)?(${self.p.field_1637}${self.p.field_1664}${self.p.field_1668}+)][g]{${match.1}${self.e.field_750.0}^if(def ${match.2}){${match.2}${self.e.field_750.0}}${match.3}}

# Тестовый комментарий
^self.replace[&field_600^;][g]{${self.e.field_750.0}}

# Тестовый комментарий
^self.replace[(${self.p.field_1664}${self.p.field_1662}\.${self.p.field_1662})^#20(?=${self.p.field_1637}${self.p.field_1664}{1,$self.field_28.field_1577}\.)][g]{${match.1}${self.e.field_750.0}}
# Тестовый комментарий
^self.replace[(${self.p.field_1668}${self.p.field_1662}\.${self.p.field_1662})^#20(?=${self.p.field_1637}(?:${self.p.field_1668}{1,$self.field_28.field_1577}|${self.p.field_633})(?:${self.p.field_1669}|${self.p.field_1662}(?:\s|^$)))][g]{${match.1}${self.e.field_750.0}}
$result[]
# Тестовый комментарий


@field_1561[]
# Тестовый комментарий
^self.replace[((?:^^|\s|${self.e.field_750.0})${self.p.field_1645}\^$?${self.p.field_633}${self.p.field_1637})\—(?=${self.p.field_1637}${self.p.field_633}(?:${self.p.field_1640}|-${self.p.field_1177}{1,2}${self.p.field_1640}))][g]{${match.1}${self.e.field_827.0}}
^self.replace[((?:^^|\s|${self.e.field_750.0})${self.p.field_1645}${self.p.field_1648}${self.p.field_1637})\—(?=${self.p.field_1637}${self.p.field_1648}(?:${self.p.field_1640}|-${self.p.field_1177}{1,2}${self.p.field_1640}))][g]{${match.1}${self.e.field_827.0}}

# Тестовый комментарий
^self.replace[(^#20|${self.e.field_750.0})(?:${self.p.field_1637})-(\d)][field_119]{${match.1}${self.e.field_826.0}${match.2}}

# Тестовый комментарий
^self.replace[(${self.e.field_750.0}${self.e.field_749.0})${self.e.field_750.0}][g]{${match.1}^#20}
$result[]
# Тестовый комментарий


@field_1565[a;b][o;c;field_1685;field_1686;t;TestType_1687;TestType_1688;TestType_1689;TestType_1690;field_1691;field_1692;field_1693;field_1694]
$t[^a.split[ ;field_1695]]
$TestType_1687[$self.e.[$t.0].0]
$TestType_1688[$self.e.[$t.1].0]

^if($t.0 ne field_810 && $t.1 ne field_810){
	^self.field_1612[(${self.p.field_1667}|[-\.])(^#22)((?!${self.p.field_1637}(?:\s|${self.e.field_750.0}))[^^^#22]{1,1022}?(?!(?:\s|${self.e.field_750.0})${self.p.field_1637})[^^^#22]{0,1004})\2(?=${self.p.field_1637}(?:${self.p.field_1663}|${self.p.field_1640}|[-\*]|${self.p.field_1696}\d${self.p.field_1696}))][g]{${match.1}${TestType_1687}${match.3}${TestType_1688}}
}

$t[^b.split[ ;field_1695]]
$TestType_1689[$self.e.[$t.0].0]
$TestType_1690[$self.e.[$t.1].0]
^if($TestType_1687 ne $TestType_1689 && $TestType_1688 ne $TestType_1690){
	^self.field_1612[(${TestType_1687}[^^${TestType_1687}${TestType_1688}]{0,1021})${TestType_1687}([^^${TestType_1687}${TestType_1688}]{0,1021})${TestType_1688}][g]{${match.1}${TestType_1689}${match.2}${TestType_1690}}
}


# Тестовый комментарий
^self.replace[\^#22(\TestType_583[^^\^#22${TestType_1687}${TestType_1689}${TestType_1688}${TestType_1690}]*)([${TestType_1687}${TestType_1689}])][g]{${match.2}${match.1}${match.2}}
$result[]
# Тестовый комментарий


@field_1568[]
# Тестовый комментарий
# Тестовый комментарий
^self.replace[(\d\s*)(')(?=${self.p.field_1640})][g]{${match.1}${self.e.field_831.0}}
^self.replace[(\d\s*)(\")(?=${self.p.field_1640})][g]{${match.1}${self.e.TestType_832.0}}
^self.replace[\'][g]{${self.e.field_837.0}}
$result[]
# Тестовый комментарий


@field_1569[][s;r]
$self.text[^field_719:field_727[$self.text][$.type($self.field_28.field_1575)$.group[field_729]]]
$self.text[^field_719:field_727[$self.text][$.type($self.field_28.field_1572)]]
^if($self.field_28.field_1572 != $self.field_28.field_1573){
	^self.replace[$self.e.field_750.[$self.field_28.field_1572]][g]{$self.e.field_750.[$self.field_28.field_1573]}
}
^if($self.field_28.field_1572 != $self.field_28.field_1574){
	^self.replace[$self.e.field_1091.[$self.field_28.field_1572]][g]{$self.e.field_1091.[$self.field_28.field_1574]}
}

^if(!$self.field_28.field_1587){
	^self.field_1612[(^#0A?)${self.p.field_1608}(\d+)${self.p.field_1609}][g]{$s[$self.field_751.[${match.2}]]^if(^s.pos[^#0A] == 0){^s.mid(1)}{${match.1}$s}}
	^self.replace[(<field_178(\s[^^>]*)?>${self.e.field_835.[$self.field_28.field_1572]}(\s+|$self.e.field_750.[$self.field_28.field_1573])?</field_178>|$self.e.field_835.[$self.field_28.field_1572])][g]{<field_178 class="field_835">$self.e.field_835.[$self.field_28.field_1572]</field_178>${match.3}}
}{
# Тестовый комментарий
	$r[^regex::create[^^\/(p(field_1699)?|h([field_1596]|r)|br|d(field_1700|e?l)|(u|o)field_1701|table|t[field_743]|field_776|field_762|field_785|form|field_798|field_791|script)^$]]
	^self.field_1612[${self.p.field_1608}(\d+)${self.p.field_1609}][g]{^if(^self.field_751.[${match.1}].match[$r])[^#0A]}
}
$result[]
# Тестовый комментарий


@field_1570[][s;field_1702;r;field_1703]
^if(!$self.field_28.field_1587){
	^self.field_1612[(<field_796[^^>]*>(?!<field_796))(<(\/?\w+)(\s+[^^>]*)*>)(?![^^\s]*</\3>)][g]{${match.2}${match.1}}
	^self.field_1612[(<field_796[^^>]*>)(<field_796[^^>]*>)][g]{${match.1}}
	^self.replace[(<field_796[^^>]*>(?:<(\w+)(?:\s+[^^>]*)?>(?:[^^<]*|.*?)</\2>|\s*<[field_746][^^>]*\/>\s*|[^^<\s]+?)+)(<[field_746][^^>]*\/>)?][g]{${match.1}</field_796>${match.3}}
	^self.field_1612[(<field_796[^^>]*>)(<(\w+)(\s+[^^>]*)*>)(\TestType_583*?)(</\3>)(</field_796>)(\s)][g]{${match.2}${match.1}${match.5}${match.7}${match.6}${match.8}}
# Тестовый комментарий
	$r[^regex::create[($self.e.field_750.[$self.field_28.field_1573]|</?field_796[^^>]*>)+][g]]
	$field_1703[^regex::create[</?[field_733][^^>]*>][g]]
	^self.replace[(<field_796[^^>]*>)([^^<]*|.*?)(</field_796>)][g]{$s[^match.2.match[$r][][^#20]]$field_1702[^s.match[$field_1703][][]]^if(^field_1702.length[] < 30){${match.1}${s}${match.3}}{$s}}
	^self.replace[<\/field_796><field_796[^^>]*>][g]{}
}
# Тестовый комментарий


@field_1612[field_345;options;field_772][field_1705]
$field_1705[^self.field_1706[$field_345][$options]]
^while(^self.text.match[$field_1705]){
	$self.text[^self.text.match[$field_1705][]{$field_1707.match[$match]$field_772}]
}
$result[]
# Тестовый комментарий


@replace[field_345;options;field_772]
$self.text[^self.text.match[^self.field_1706[$field_345][$options]][]{$field_1707.match[$match]$field_772}]
$result[]
# Тестовый комментарий


@match[field_345;options][field_1705]
$result(^self.text.match[^self.field_1706[$field_345][$options]])
# Тестовый комментарий


@field_1706[field_345;options]
$result[^regex::create[$field_345][$options]]
# Тестовый комментарий


@clear[field_175]
^if($status:memory.used - $self.memory > $self.field_28.memory){
	^memory:compact[]
	$self.memory($status:memory.used)
}
# Тестовый комментарий
# Тестовый комментарий
$result[]
# Тестовый комментарий


@field_1186[]
$self.field_1185(true)

$self.e[$field_719:field_757.all]

# Тестовый комментарий
$self.p[^hash::create[]]

# Тестовый комментарий
$self.p.field_1608[^#02]
$self.p.field_1609[^#02]
$self.p.field_1637[(?:${self.p.field_1608}\d+${self.p.field_1609})*]
$self.p.field_1696[(?:${self.p.field_1608}\d+${self.p.field_1609})+]

# Тестовый комментарий
$self.p.field_1662[${self.p.field_1637}(?:[field_1042®°field_1709´¶™+−±\*/]${self.p.field_1637}){0,4}]

# Тестовый комментарий
$self.p.field_1712[\.\:\^;\!\?…]
$self.p.field_1641[(?:${self.p.field_1637}[${self.p.field_1712}]+${self.p.field_1637})]

# Тестовый комментарий
$self.p.field_1672[${self.p.field_1662}(?:[\s${self.e.field_750.0}]+|^$)]
$self.p.field_1713[${self.p.field_1662}(?:[%\^#29\^#5d\^#7d>\,\"${self.p.field_1712}]{1,4}${self.p.field_1662})]
$self.p.field_1669[${self.p.field_1713}{1,6}]
$self.p.field_1663[${self.p.field_1669}${self.p.field_1672}]
$self.p.field_1643[${self.p.field_1637}${self.p.field_1713}{0,4}]
$self.p.field_1640[${self.p.field_1643}${self.p.field_1672}]

$self.p.field_1714[[\s${self.e.field_750.0}]]
$self.p.field_1679[(?:${self.p.field_1662}[\^#28\^#5b\^#7b<\"\°\+]{1,4}${self.p.field_1662})]
$self.p.field_1715[${self.p.field_1714}${self.p.field_1679}{1,4}]
$self.p.field_1716[(?:${self.p.field_1662}[\^#28\^#5b\^#7b<]{1,4}${self.p.field_1662})]
$self.p.field_1673[${self.p.field_1714}${self.p.field_1716}{1,4}]
$self.p.field_1645[${self.p.field_1662}${self.p.field_1679}?${self.p.field_1662}]
$self.p.field_1667[${self.p.field_1714}${self.p.field_1645}]

# Тестовый комментарий
^field_1170:field_1186[]
$self.p.field_1668[${field_1170:field_1193}&%©\^$€£¥₽¤^#cc^#81]
$self.p.field_1664[${field_1170:field_1191}]
$self.p.field_1678[[^^${self.p.field_1664}]]
$self.p.field_1177[${self.p.field_1668}${self.p.field_1664}]
$self.p.field_1642[[\d${self.p.field_1177}]]

$self.p.field_1668[[${self.p.field_1668}]]
$self.p.field_1664[[${self.p.field_1664}]]
$self.p.field_1177[[${self.p.field_1177}]]

$self.p.field_633[(?:[#\.\,\+\-±−]?(?:\d+(?:[\.\,\:]\d+)*|[field_1717]))]
$self.p.field_1648[(?:(?<![TestType_1718])[TestType_1719]+(?![TestType_1718]))]

# Тестовый комментарий
$self.p.field_1654[(?:field_1221|field_1721|field_107|field_1359|field_1722|field_1723|(?<=field_1724^#20)field_1213|field_1725)]
$self.p.field_1665[(?:field_116|field_1355|field_120|field_1388|field_1360|field_1214|field_407|by|in|field_391)]
$result[]
# Тестовый комментарий
