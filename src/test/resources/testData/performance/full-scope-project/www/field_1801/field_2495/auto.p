@field_2496[][locals]
^field_2706[]
^field_2707[]


@field_2706[][locals]
# Тестовый комментарий
$field_1815(^int:sql{select count(*) from field_2709})
$list[^table::sql{
	SELECT
		r.field_2208, r.field_2132, r.id, r.field_2135, '' AS field_2710, '' AS field_2175, '' AS field_2711, '' AS field_2693, r.field_2211
	FROM
		field_1785 AS r
	WHERE
		(
			locate('TestType_2712 field_64', r.field_2211) > 0
			OR locate('TestType_77 field_78 field_79', r.field_2211) > 0
		)
		AND r.field_2075 is NULL /* field_2261 TestType_2687 */
		^if(def $form:field_2713){
			AND r.field_2208 in (SELECT field_2714 FROM field_2709 WHERE field_2715 IS NULL)
			^if(def $form:field_2716){
				AND r.field_2208 = '$form:field_2716'
			}
		}{
			AND r.field_2208 not in (SELECT field_2714 FROM field_2709)
			^if($field_1815){
				AND r.field_2136 >= field_2157(now(), field_2151 10 day)
			}
		}
		AND r.field_2320 = 0
}]

^list.menu{
	$text[$list.field_2211]
	$text[^text.match[<b>TestType_77 field_78 field_79 field_64:</b>][i]{TestType_77 field_78 field_79 field_64:}]
	$text[^text.match[TestType_77 field_78 field_79 field_64:][i]{TestType_2712 field_64: }]
	$text[^text.match[TestType_2712 field_64 \(TestType_2712 field_391 field_1226 field_694\)\s+][i][TestType_2712 field_64: ]]
	$text[^text.match[TestType_2712 field_64 \(TestType_2712 field_391 field_1226 field_694\):\s+][i][TestType_2712 field_64: ]]
	$text[^text.match[TestType_2712 field_64\s+][i][TestType_2712 field_64: ]]
	$text[^text.match[TestType_2712 field_64:\s+][i][TestType_2712 field_64: ]]
	$text[^text.match[<b>TestType_77 field_78 field_79</b>\s+][i][TestType_2712 field_64: ]]
	$list.field_2211[$text]

	$field_2710[]
	$field_2258[^text.match[TestType_2712 field_64:\s+(.+?)^$][i]{
		$t[^match.1.split[^#0A]]
		$field_2710[^t.field_759.trim[]]
		$t[^field_2710.split[,]]
		$field_2710[^t.field_759.trim[]]
		$field_2710[^field_2710.replace[/TestType_2717;]]
	}]
	$list.field_2710[$field_2710]
	^if(def $field_2710){
		^rem{Тестовый комментарий: field_2718 field_2719 field_2720}
		$field_2721[^table::sql{
			SELECT
				field_674
			FROM
				field_2698
			WHERE
				name = '$field_2710'
				AND field_674 is not null
		}]

		$field_2722[^table::sql{
			select
				s.field_674, field_2723.field_2693, field_2723.field_2714
			from
				field_2698 AS s
				,field_2724 AS field_2723
			where
				(
					s.name = '$field_2710'
					^if($field_2721){
						OR field_674 in (^field_2721.menu{'$field_2721.field_674'}[,])
					}
				)
				AND s.id = field_2723.field_2693
				AND field_2723.field_2714 = $list.field_2208
			GROUP BY field_2723.field_2693
		}]
		^if(def $form:field_2716){
			^field_130[
				$.field_2722[$field_2722]
				$.field_2721[$field_2721]
				$.sql[
					select
						s.field_674, field_2723.field_2693, field_2723.field_2714
					from
						field_2698 AS s
						,field_2724 AS field_2723
					where
						s.name = '$field_2710'
						AND s.id = field_2723.field_2693
						AND field_2723.field_2714 = $list.field_2208
					GROUP BY field_2723.field_2693
				]
			]
		}

		^if(^field_2722.count[] > 1){
			^continue(!def $field_2722.field_674)
			$field_2725[^hash::create[]]
			^field_2722.menu{
				$field_2725.[$field_2722.field_674][]
			}
			^if(^field_2725._count[] == 1){
				$field_2722[^field_2722.select(^field_2722.line[] == 1)]
			}
		}

		^if(^field_2722.count[] > 1){^field_130[$.[$field_2710][$field_2722]]}

		^if(^field_2722.count[] == 1){
			$list.field_2175[$field_2722.field_674]
			$list.field_2693[$field_2722.field_2693]
			^if(def $list.field_2175){
				$list.field_2711[^string:sql{select concat(field_682, ' ', field_2621) from field_1975.field_1805 where field_674 = '$list.field_2175'}]
			}
		}
	}
}

$field_686[^list.select(def $list.field_2175)]
^field_686.menu{
	<a href="https://reports.field_1859.field_1205/item/$field_686.field_2132">$field_686.field_2135</a>: <a href="https://field_2726.field_1859.field_1205/$field_686.field_2175">$field_686.field_2711</a>
}[<br />]

^list.menu{
	$field_2546(^int:sql{select count(*) from field_2709 where field_2714 = $list.field_2208})
	^void:sql{^if($field_2546){update;insert into} field_2709 set
		^if(def $list.field_2175){field_2715 = '$list.field_2175',}
		^if(def $list.field_2693){field_2693 = '$list.field_2693',}
		field_2714 = $list.field_2208
		^if($field_2546){
			WHERE field_2714 = $list.field_2208
		}
	}
}

^if(def $form:field_137){
	^field_44[
		$.[list (^list.count[])][$list]
	]
}


@field_2707[][locals]
$list[^table::sql{
	SELECT
		m.field_2714, m.field_2715,
		r.field_2136, r.field_2132, r.field_2135, r.id
	FROM
		field_2709 AS m,
		field_1785 AS r
	WHERE
# Тестовый комментарий
		m.field_2727 is null
		AND r.field_2208 = m.field_2714
		AND r.field_2186 = 1
		AND r.field_2154 = 0
}]
^if(!$list){^return[]}

$TestType_1853[^TestType_1853::create[]]
$TestType_1854[^TestType_1854::create[]]

$field_2583[^TestType_1854.field_33[field_786=field_2584]]
$field_2583[^hash::sql{select field_674, field_674, field_697, concat(field_682, ' ', field_2621) AS name from field_1975.field_1805 where field_697 in (^field_2583.foreach[id;]{$id}[,])}]

^list.menu{
	$users[^table::sql{SELECT field_2165 FROM field_2182 WHERE field_2159 = $list.id AND field_2165 is not null}]
	$field_2728[
		$.field_697(0)
		$.field_1879(0)
		$.field_698(0)
		$.field_2727(0)
	]
	^users.menu{
		$field_697[^TestType_1854.field_33[field_786=field_1935&field_1874=$users.field_2165]]
		^continue(!$field_697.id)
		$field_1805[^TestType_1854.field_33[field_786=field_1937&id=$field_697.id]]
		$field_2728.field_697($field_1805.id)
		$field_2728.field_1879($field_1805.field_699)

		$field_1899[^TestType_1854.field_33[field_786=field_2220&field_697=$field_1805.id&field_2729=$list.field_2136]]
		^if($field_1899){
			^field_1899.foreach[;v]{
				^if($v.status eq 'open'){
					$field_2728.field_698($v.id)
					^break[]
				}
			}
			^if(!$field_2728.field_698){
				$field_1891[^field_1899.at[first]]
				$field_2728.field_698($field_1891.id)
			}

		}
		^break($field_2728.field_697 && $field_2728.field_1879 && $field_2728.field_698)
	}

	^if($field_2728.field_697 && ^field_2583.contains[$list.field_2715]){
		$field_2730[
			$.type[field_196]
			$.dt[$list.field_2136]
			$.field_1894[$field_2583.[$list.field_2715].field_697]
			$.field_693[TestType_2712 TestType_2731]
			$.field_700[<a href="https://reports.field_1859.field_1205/item/$list.field_2132">$list.field_2135</a>, TestType_2712 TestType_2731: <a href="https://field_2726.field_1859.field_1205/$list.field_2715">$field_2583.[$list.field_2715].name</a>]
			$.field_2223[1]
		]
		^field_2730.add[^hash::create[$field_2728]]
		^field_2730.delete[field_2727]

		$add[^TestType_1853.field_1884[$field_2730]]
		$field_2728.field_2727($add.id)
	}

	^void:sql{update field_2709 set field_2727 = $field_2728.field_2727, field_697 = '$field_2728.field_697', field_1879 = '$field_2728.field_1879', field_698 = '$field_2728.field_698' where field_2714 = $list.field_2714}
}
^field_44[$list]
