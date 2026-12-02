@auto[]
$MAIN:TestType_2732[
	$.field_2690[^hash::create[]]
	$.field_1182[^hash::create[]]
]

@field_2493[list][locals]
$field_2546[^hash::create[]]
^if(!$list){^return[]}
$field_2546[^hash::sql{select DISTINCT field_2714 FROM field_2733 WHERE field_2714 in (^list.foreach[;v]{$v.field_2208}[,])}]
$i(0)
^list.foreach[;v]{
	^continue(^field_2546.contains[$v.field_2208])
	^v.items.foreach[;field_2062]{
		^field_2062.files.foreach[;field_2185]{
			^continue(!$field_2185.field_2531)
# Тестовый комментарий
			^if(0){
				^field_2734[$v.field_2208;$field_2185.field_2208;$field_2185.field_2376]
			}(-f $field_2185.field_2378){
				^field_2735[$v.field_2208;$field_2185.field_2208;$field_2185.field_2378]
			}{
# Тестовый комментарий
			}
		}
	}
	^i.inc[]
	^if($i%10 == 0){
		^memory:compact[]
	}
}

@field_2734[field_2208;field_2736;src][locals]
$data[^field_2737[$src]]
^field_2738[$field_2208;$field_2736;$data.field_1182]

@field_2737[src][locals]
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
$list[$json.response.field_2739]
$field_87[
	$.field_1182[^hash::create[]]
]
^if(!$list){^return[$field_87]}
^list.foreach[;v]{
	^v.field_2740.foreach[;field_2062]{
		^field_2062.field_1182.foreach[;field_2185]{
			$s[^field_2741[$field_2185.field_2742]]
			^if(!^field_87.field_1182.contains[$s]){
				$field_87.field_1182.[$s](1)
			}{
				^field_87.field_1182.[$s].inc[]
			}
		}
	}
}

$result[$field_87]


@field_2735[field_2208;field_2736;src][locals]
$data[^field_2743[$src]]
^field_2744[$field_2208;$field_2736;$data.field_2745]
^field_2746[$field_2208;$field_2736;$data.field_2747]
^field_2738[$field_2208;$field_2736;$data.field_1182]


@field_2743[src][locals]
$f[^file::load[text;$src]]
$json[^json:parse[^taint[as-is][$f.text]]]
$list[$json.field_2691]

$field_87[
	$.field_2745[^hash::create[]]
	$.field_2747[^hash::create[]]
	$.field_1182[^hash::create[]]
]

^list.foreach[;v]{
	$field_2693[$v.field_2692.field_2694]
	$field_2748[^v.field_2692.field_2699.trim[]]
	^if($v.field_2692.field_2695){
		$field_2693[$v.field_2692.field_2695.field_674]
		$field_2748[$v.field_2692.field_2695.field_2749 $v.field_2692.field_2695.field_2750]
	}

	^if(!def $field_2693){
		^field_44[$.[!field_2693][$v]]
		^throw[;!field_2693]
	}

	^if(!^field_87.field_2745.contains[$field_2693]){
		$field_87.field_2745.[$field_2693][
			$.name[$field_2748]
			$.id[$field_2693]
			$.field_607(0)
		]
	}

	^v.field_2739.foreach[;field_2062]{
		^field_87.field_2745.[$field_2693].field_607.inc($field_2062.field_2751 - $field_2062.field_2752)
		^field_2062.field_1182.foreach[;field_2185]{
			$s[^field_2741[$field_2185.text]]
			^if(!^field_87.field_1182.contains[$s]){
				$field_87.field_1182.[$s](1)
			}{
				^field_87.field_1182.[$s].inc[]
			}
			^if(!^field_87.field_2747.contains[$field_2693]){
				$field_87.field_2747.[$field_2693][
					$.name[$field_2748]
					$.id[$field_2693]
					$.list[^hash::create[]]
				]
			}
			^if(!^field_87.field_2747.[$field_2693].list.contains[$s]){
				$field_87.field_2747.[$field_2693].list.[$s](1)
			}{
				^field_87.field_2747.[$field_2693].list.[$s].inc[]
			}
		}
	}
}
$result[$field_87]

@field_2741[s][locals]
$s[^s.match[\s+][g]{}]
$s[^s.lower[]]
$result[$s]

@field_2738[field_2208;field_2736;list][locals]
^if(!$list){^return[]}
$sql[INSERT INTO field_2733 (field_2714,  field_2736, field_2753, field_1815) VALUES]
$sql[$sql^list.foreach[field_2742;field_1815]{($field_2208, $field_2736, ^field_2754[field_1182;$field_2742], $field_1815)}[, ]]
$sql[$sql ON TestType_2755 TestType_1835 UPDATE field_1815 = VALUES(field_1815)]
^void:sql{$sql}
$result[]

@field_2744[field_2208;field_2736;list][locals]
^if(!$list){^return[]}
$sql[INSERT INTO field_2724 (field_2714, field_2736, field_2693, field_607) VALUES]
$sql[$sql^list.foreach[;data]{($field_2208, $field_2736, ^field_2756[$data], ^eval($data.field_607 / 1254))}[, ]]
$sql[$sql ON TestType_2755 TestType_1835 UPDATE field_607 = VALUES(field_607)]
^void:sql{$sql}
$result[]

@field_2746[field_2208;field_2736;list][locals]
^if(!$list){^return[]}
$sql[INSERT INTO field_2757 (field_2714, field_2736, field_2693, field_2753, field_1815) VALUES]
^list.foreach[;data]{
	$sql[$sql^data.list.foreach[field_2742;field_1815]{($field_2208, $field_2736, ^field_2756[$data], ^field_2754[field_1182;$field_2742], $field_1815)}[, ],]
}
$sql[^sql.trim[end;,]]
$sql[$sql ON TestType_2755 TestType_1835 UPDATE field_1815 = VALUES(field_1815)]
^void:sql{$sql}
$result[]

@field_2754[field_2758;field_279][locals]
$field_279[^field_279.replace[field_2759;field_1389]]
$field_279[^field_279.replace[TestType_2760;TestType_2761]]
$field_279[^field_279.trim[]]
^if(^field_279.length[] > 1169){
	$field_279[^field_279.left(1169)]
}
$field_2762[$field_279]
$field_279[^field_279.lower[]]

^if(^MAIN:TestType_2732.[$field_2758].contains[$field_279]){
	$result($MAIN:TestType_2732.[$field_2758].[$field_279])
	^return[$result]
}

$field_1812[field_2763${field_2758}field_2764]
$result(^int:sql{select id from $field_1812 where field_279 = '^taint[sql][$field_279]'}[$.field_408(0)])
^if(!$result){
	^void:sql{insert into field_2763${field_2758}field_2764 set field_279 = '^taint[sql][$field_2762]'}
	$result(^int:sql{SELECT TestType_2765()})
}
$MAIN:TestType_2732.[$field_2758].[$field_279]($result)


@field_2766[]
^field_2767[]


@field_2767[][locals]
$field_2768[^string:sql{select max(dt) from field_2769}]
^if(!def $field_2768){
	$field_2768[^string:sql{
		select
			date(field_2136)
		from
			field_1785
		WHERE
			field_2208 in (select distinct field_2714 from field_2733)
		order by field_2136
		limit 1
	}]
}
$field_2768[^date::create[$field_2768]]
$field_2768[^date::create($field_2768.year;$field_2768.month;1)]

$field_1791[^date::create[$field_2768]]
^field_1791.roll[month](-1)
$field_1792[^date::create[$field_1791]]
^field_1792.roll[month](4)

$field_2770(^int:sql{select count(*) from field_2769})
^void:sql{insert into field_2769 (dt, field_2753, field_1815)
	(SELECT
     	CONCAT(TestType_2771(r.field_2136, '%TestType_580-%m'), '-', '01'), field_2772.field_2753, sum(field_1815)
     FROM
     	field_2733 AS field_2772,
     	field_1785 AS r
     WHERE
     	field_2772.field_2714 = r.field_2208
     	AND TestType_2773(r.field_2136) >= '^field_1791.sql-string[]'
     	AND TestType_2773(r.field_2136) < '^field_1792.sql-string[]'
     GROUP BY CONCAT(TestType_2771(r.field_2136, '%TestType_580-%m'), '-', '01'), field_2772.field_2753)
	ON TestType_2755 TestType_1835 UPDATE field_1815 = VALUES(field_1815)
}

^if($field_2770 != ^int:sql{select count(*) from field_2769}){
	^field_2767[]
}


# Тестовый комментарий
# Тестовый комментарий

@field_2756[data][locals]
^if(^MAIN:TestType_2732.field_2690.contains[$data.id]){
	$result($MAIN:TestType_2732.field_2690.[$data.id])
	^return[$result]
}
$result(^int:sql{select id from field_2698 where field_2696 = '$data.id'}[$.field_408(0)])
^if(!$result){
	^void:sql{insert into field_2698 set field_2696 = '$data.id', name = '$data.name'}
	$result(^int:sql{select TestType_2765()})
}
$MAIN:TestType_2732.field_2690.[$data.id]($result)


@field_2494[][locals]
$field_2145[]
$now[^date::now[]]
^if(-f 'field_2774/field_2494.field_2775'){
	$dt[^table::load[field_2774/field_2494.field_2775]]
	$field_2145[$dt.dt]
}
^if(^now.sql-string[date] eq $field_2145){^return[]}

^field_2776[]

^if($now.day < 5){
	^now.roll[month](-1)
	^field_2776[$now]
}
$now[^date::now[]]
$dt[^table::create{dt
^now.sql-string[date]}]
^dt.save[field_2774/field_2494.field_2775]


@field_2776[dt]
^if(!$dt){$dt[^date::now[]]}
$dt[^date::create($dt.year;$dt.month;1)]
^if($field_2777){^dt.roll[day](-1)}

$field_2778[^date::create($dt.year;$dt.month;1)]
$field_2779[^date::create($dt.year;$dt.month;^dt.last-day[];23;59;59)]

$field_2780[^date::create($dt.year;$dt.month;1)]
^while($field_2780.month != 1 && $field_2780.month != 4 && $field_2780.month != 7  && $field_2780.month != 10){^field_2780.roll[month](-1)}
$field_2781[^date::create($field_2780)]
^field_2781.roll[month](2)
$field_2781[^date::create($field_2781.year;$field_2781.month;^field_2781.last-day[];23;59;59)]

$field_2782[^date::create($dt.year;1;1)]
$field_2783[^date::create($dt.year;12;31;23;59;59)]

$field_87[
	$.month[^field_2784[$field_2778;$field_2779]]
	$.field_2785[^field_2784[$field_2780;$field_2781]]
	$.year[^field_2784[$field_2782;$field_2783]]
]
^field_87.foreach[field_2786;v]{
	^void:sql{DELETE from field_2787 WHERE dt = '^v.field_1791.sql-string[date]' AND field_2786 = '$field_2786'}
	$f[field_2788,field_2789,field_2790,field_2791,field_2792,field_2793,field_2794]
	$f[^f.split[,]]
	^v.data.foreach[;field_2062]{
		^void:sql{insert into field_2787 set
			dt = '^v.field_1791.sql-string[date]',
			field_2786 = '$field_2786',
			field_697 = '$field_2062.field_697'
			^f.menu{, $f.field_759 = '$field_2062.[$f.field_759]'}
		}
	}
}

@field_2784[field_1791;field_1792][locals]
^use[/stat/auto.p]
$MAIN:field_2795[$field_1791]
$MAIN:field_2796[$field_1792]
$data[^field_2797[]]
$result[
	$.field_1791[$field_1791]
	$.field_1792[$field_1792]
	$.data[$data]
]
